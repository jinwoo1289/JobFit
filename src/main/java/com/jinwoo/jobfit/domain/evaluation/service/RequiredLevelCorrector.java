package com.jinwoo.jobfit.domain.evaluation.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.jinwoo.jobfit.domain.evaluation.service.JobPostingSectionSplitter.SectionLine;
import com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;

/**
 * LLM이 우대로 뽑은 기술이 공고 원문의 자격요건 섹션에도 적혀 있으면 필수로 올린다.
 * 필수 판정은 지원 불가로 이어지므로 확실하지 않으면 우대로 둔다.
 * 예외로, 택1로 묶을 때는 LLM이 단독 필수로 뽑은 기술도 그룹으로 옮기므로 기존 필수 요건이 느슨해진다.
 * - 자격요건 섹션이라도 "~우대", "~면 좋음", "학습 가능", "스택 무관" 문장은 근거로 보지 않는다.
 * - 통합 섹션(자격 및 우대사항)은 "보유자", "가능자"처럼 요구하는 문장만 근거로 본다.
 * - 신입 조건과 경력 조건이 나뉜 공고에서 경력 조건에만 있는 기술은 올리지 않는다.
 * - "A 또는 B", "A나 B"는 둘 다 추출됐을 때만 택1 그룹으로 넣는다. "A/B"는 택1인지 알 수 없어 올리지 않는다.
 */
class RequiredLevelCorrector {

    /**
     * 자격요건 문장에서 찾은 근거. 기술명은 추출 결과의 표기 그대로다.
     * alone: 단독으로 요구한 기술, slashed: "A/B"로만 적힌 기술, choices: 모두 추출된 택1,
     * partlyExtracted: 나머지 선택지가 추출되지 않았거나 읽어 내지 못한 택1의 기술.
     */
    record Evidence(Set<String> alone, Set<String> slashed, List<List<String>> choices, Set<String> partlyExtracted) {
    }

    private enum Applicant { ALL, NEW_GRADUATE, CAREER }

    /** skill이 null이면 추출되지 않은 이름이다. */
    private record Mention(int start, int end, String skill) {
    }

    private static final Pattern LEARNABLE_OR_ANY_STACK = Pattern.compile(
            "학습\\s*(?:이\\s*)?가능|업무에\\s*따라\\s*학습|(?:스택|언어|기술|프레임워크)[^.]{0,15}무관");
    private static final Pattern DEMANDING_SENTENCE = Pattern.compile(
            "보유자|가능자|가능한\\s*분|에\\s*대한\\s*이해");

    // "[경력]", "* 경력"처럼 줄 전체가 지원 구분인 소제목과, "[경력] 내용", "경력: 내용"처럼 그 줄에만 적용되는 구분.
    private static final String LEADING_SYMBOLS = "^[^\\p{L}\\p{N}\\[【(]+";
    private static final Pattern APPLICANT_SUBTITLE = Pattern.compile(
            "[\\[【(]?\\s*(신입|경력|공통)(?:직|사원|자)?\\s*[\\]】)]?\\s*[:：]?");
    private static final Pattern APPLICANT_INLINE = Pattern.compile(
            "(?:[\\[【(]\\s*(신입|경력)(?:직|사원|자)?\\s*[\\]】)]\\s*[:：]?|(신입|경력)(?:직|사원|자)?\\s*[:：])\\s*\\S.*");
    private static final Pattern BRACKET_ONLY = Pattern.compile("[\\[【][^\\]】]+[\\]】]\\s*[:：]?");

    // 기술명 바로 뒤에 영단어가 이어지면 더 긴 기술명(Spring Boot, SQL Server)으로 본다. 아래 단어는 이름의 일부가 아니다.
    private static final Pattern NEXT_WORD = Pattern.compile("[ -]([A-Za-z][A-Za-z0-9.+#]*)");
    private static final Set<String> NOT_NAME_WORDS = Set.of("or", "and", "with", "based", "framework");
    private static final Pattern SQL_PRODUCT_PREFIX = Pattern.compile("(?:MS|Microsoft|Azure|Spark)[ -]$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANY_NAME = Pattern.compile(
            "(?<![A-Za-z0-9])(?!(?:or|and|with)\\b)[A-Za-z][A-Za-z0-9.+#-]*(?: [A-Z][A-Za-z0-9.+#-]*)*");

    private static final String OR = "또는|혹은|(?<![A-Za-z])or(?![A-Za-z])";
    private static final String ONE_OF = "중\\s*(?:에서\\s*)?(?:하나|한\\s*가지|1\\s*(?:개|가지|종))";
    // "Java나 Kotlin"의 조사. 다른 말에도 흔히 붙으므로 기술명 바로 뒤에 있을 때만 택1로 본다.
    private static final String OR_PARTICLE = "이?나(?=\\s)";
    private static final Pattern OR_PARTICLE_AFTER_NAME = Pattern.compile("^" + OR_PARTICLE);
    private static final Pattern OR_WORD = Pattern.compile(OR + "|" + OR_PARTICLE);
    private static final Pattern CHOICE_MARKER = Pattern.compile(OR + "|" + ONE_OF);
    private static final Pattern NAME_SEPARATOR = Pattern.compile("[\\s(]*(?:(?:,|·|/|및|와|과|" + OR + "|" + OR_PARTICLE + ")[\\s(]*)+");
    private static final Pattern ONE_OF_AFTER_NAMES = Pattern.compile("^[^,.]{0,12}?" + ONE_OF);
    private static final Pattern AND_WORD = Pattern.compile("및|와|과");

    private final JobPostingSectionSplitter sectionSplitter = new JobPostingSectionSplitter();

    JobRequirementExtraction correct(String description, JobRequirementExtraction extraction) {
        if (extraction.preferredSkills().isEmpty()) {
            return extraction;
        }
        Evidence evidence = collectEvidence(description, extraction);
        List<String> required = new ArrayList<>(extraction.requiredSkills());
        List<List<String>> anyOf = new ArrayList<>(extraction.requiredAnyOf());
        List<String> preferred = new ArrayList<>(extraction.preferredSkills());

        for (String skill : extraction.preferredSkills()) {
            if (evidence.alone().contains(skill) && !containsName(allRequired(required, anyOf), skill)) {
                required.add(skill);
                preferred.remove(skill);
            }
        }
        for (List<String> choice : evidence.choices()) {
            addChoice(choice, evidence, required, anyOf, preferred);
        }
        if (preferred.size() == extraction.preferredSkills().size()) {
            return extraction;
        }
        return new JobRequirementExtraction(
                List.copyOf(required),
                List.copyOf(anyOf),
                List.copyOf(preferred),
                extraction.minYears(),
                extraction.maxYears(),
                extraction.newGraduateAllowed(),
                extraction.requiredCertificates(),
                extraction.preferredCertificates(),
                extraction.jobCategory()
        );
    }

    // 선택지 중 하나가 다른 문장에서 단독으로 필수면 택1은 이미 충족되므로 나머지를 우대로 둔다.
    // 단독 근거가 없는데 LLM이 한쪽만 필수로 뽑았으면 그 기술을 단독 필수에서 빼고 그룹에 넣는다.
    private static void addChoice(List<String> choice, Evidence evidence, List<String> required,
                                  List<List<String>> anyOf, List<String> preferred) {
        List<String> promoted = choice.stream()
                .filter(preferred::contains)
                .filter(skill -> !containsName(allRequired(required, anyOf), skill))
                .toList();
        boolean satisfiedAlone = choice.stream().anyMatch(skill -> containsName(required, skill)
                && (evidence.alone().contains(skill) || evidence.slashed().contains(skill)));
        if (promoted.isEmpty() || satisfiedAlone) {
            return;
        }
        List<List<String>> overlapping = anyOf.stream()
                .filter(group -> group.stream().anyMatch(skill -> containsName(choice, skill)))
                .toList();
        if (!overlapping.stream().allMatch(group -> group.stream().allMatch(skill -> containsName(choice, skill)))) {
            return; // 기존 그룹에 원문의 선택지가 아닌 기술이 있으면 어느 쪽이 맞는지 알 수 없다.
        }
        anyOf.removeAll(overlapping);
        anyOf.add(choice);
        required.removeIf(skill -> containsName(choice, skill));
        preferred.removeAll(promoted);
    }

    Evidence collectEvidence(String description, JobRequirementExtraction extraction) {
        List<String> skills = Stream.concat(
                extraction.requiredSkillGroups().stream().flatMap(List::stream),
                extraction.preferredSkills().stream()).distinct().toList();
        Evidence evidence = new Evidence(new LinkedHashSet<>(), new LinkedHashSet<>(), new ArrayList<>(), new LinkedHashSet<>());
        for (SectionLine line : linesForNewGraduate(sectionSplitter.split(description))) {
            for (String sentence : SqlRequirementCorrector.SENTENCE_END.split(line.text())) {
                if (isDemanding(line.section(), sentence)) {
                    collect(sentence, skills, evidence);
                }
            }
        }
        return evidence;
    }

    private static boolean isDemanding(JobPostingSection section, String sentence) {
        if (section != JobPostingSection.REQUIRED && section != JobPostingSection.COMBINED) {
            return false;
        }
        if (SqlRequirementCorrector.PREFERRED_SENTENCE.matcher(sentence).find()
                || LEARNABLE_OR_ANY_STACK.matcher(sentence).find()) {
            return false;
        }
        return section == JobPostingSection.REQUIRED || DEMANDING_SENTENCE.matcher(sentence).find();
    }

    // 같은 종류의 섹션에 신입 조건과 경력 조건이 모두 있을 때만 경력 조건 줄을 뺀다. 제목 줄도 뺀다.
    private static List<SectionLine> linesForNewGraduate(List<SectionLine> lines) {
        List<Applicant> applicants = new ArrayList<>();
        Set<JobPostingSection> withNewGraduate = EnumSet.noneOf(JobPostingSection.class);
        Applicant current = Applicant.ALL;
        for (SectionLine line : lines) {
            String text = line.text().replaceFirst(LEADING_SYMBOLS, "").strip();
            Matcher subtitle = APPLICANT_SUBTITLE.matcher(text);
            Matcher inline = APPLICANT_INLINE.matcher(text);
            Applicant applicant;
            if (line.heading()) {
                current = applicantInHeading(text);
                applicant = current;
            } else if (subtitle.matches()) {
                current = applicantOf(subtitle.group(1));
                applicant = current;
            } else if (inline.matches()) {
                applicant = applicantOf(inline.group(1) != null ? inline.group(1) : inline.group(2));
            } else {
                if (BRACKET_ONLY.matcher(text).matches()) {
                    current = Applicant.ALL;
                }
                applicant = current;
            }
            applicants.add(applicant);
            if (applicant == Applicant.NEW_GRADUATE) {
                withNewGraduate.add(line.section());
            }
        }
        List<SectionLine> result = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            SectionLine line = lines.get(i);
            boolean careerOnly = applicants.get(i) == Applicant.CAREER && withNewGraduate.contains(line.section());
            if (!line.heading() && !careerOnly) {
                result.add(line);
            }
        }
        return result;
    }

    // "[자격요건 - 경력]"처럼 섹션 제목에 지원 구분이 붙은 경우. "신입/경력"은 나뉜 것이 아니다.
    private static Applicant applicantInHeading(String title) {
        boolean newGraduate = title.contains("신입");
        boolean career = title.contains("경력");
        if (newGraduate == career) {
            return Applicant.ALL;
        }
        return newGraduate ? Applicant.NEW_GRADUATE : Applicant.CAREER;
    }

    private static Applicant applicantOf(String word) {
        return switch (word) {
            case "신입" -> Applicant.NEW_GRADUATE;
            case "경력" -> Applicant.CAREER;
            default -> Applicant.ALL;
        };
    }

    private static void collect(String sentence, List<String> skills, Evidence evidence) {
        List<Mention> mentions = findMentions(sentence, skills);
        Set<Integer> readMarkers = new TreeSet<>();
        List<Mention> outsideChoice = new ArrayList<>();
        for (List<Mention> names : splitByConnection(sentence, mentions)) {
            if (names.size() < 2 || !isChoice(sentence, names)) {
                outsideChoice.addAll(names);
                continue;
            }
            markerPositions(sentence).filter(position -> position > names.getFirst().start()
                    && position < choiceEnd(sentence, names)).forEach(readMarkers::add);
            collectChoice(sentence, names, evidence);
        }
        // 어느 기술에 걸리는지 읽어 내지 못한 택1 표현이 있으면 그 문장의 나머지 기술도 올리지 않는다.
        boolean unreadChoice = !markerPositions(sentence).allMatch(readMarkers::contains);
        for (Mention mention : outsideChoice) {
            if (mention.skill() == null) {
                continue;
            }
            boolean choiceWithUnknown = OR_PARTICLE_AFTER_NAME.matcher(sentence.substring(mention.end())).find();
            if (unreadChoice || choiceWithUnknown) {
                evidence.partlyExtracted().add(mention.skill());
            } else if (isSlashed(sentence, mention)) {
                evidence.slashed().add(mention.skill());
            } else {
                evidence.alone().add(mention.skill());
            }
        }
    }

    private static void collectChoice(String sentence, List<Mention> names, Evidence evidence) {
        String text = sentence.substring(names.getFirst().start(), names.getLast().end());
        List<String> choice = names.stream().map(Mention::skill).filter(Objects::nonNull).distinct().toList();
        if (names.stream().anyMatch(name -> isSlashed(sentence, name))) {
            evidence.slashed().addAll(choice);
            return;
        }
        // "A와 B 또는 C"는 묶이는 범위를 알 수 없다. "A와 B 중 하나"는 분명하다.
        boolean ambiguous = OR_WORD.matcher(text).find() && gaps(sentence, names).anyMatch(gap -> AND_WORD.matcher(gap).find());
        boolean allExtracted = names.stream().allMatch(name -> name.skill() != null);
        if (allExtracted && choice.size() == 1) {
            evidence.alone().addAll(choice); // "ECS 또는 EKS"는 어느 쪽이든 AWS다. 묶이는 범위가 모호해도 결과가 같아 ambiguous보다 먼저 본다.
            return;
        }
        if (ambiguous || !allExtracted) {
            evidence.partlyExtracted().addAll(choice);
            return;
        }
        evidence.choices().add(choice);
    }

    private static List<Mention> findMentions(String sentence, List<String> skills) {
        List<Mention> candidates = new ArrayList<>();
        for (String skill : skills) {
            addMatches(candidates, namePattern(skill), sentence, skill);
            // SQL과 AWS는 후처리가 붙인 이름이라, 원문에는 "RDBMS"나 "EC2"로만 적혀 있을 수 있다.
            if (skill.strip().equalsIgnoreCase("SQL")) {
                addMatches(candidates, SqlRequirementCorrector.RELATIONAL_DB_TERM, sentence, skill);
            }
            if (skill.strip().equalsIgnoreCase(AwsServiceMerger.AWS)) {
                addMatches(candidates, AwsServiceMerger.AWS_TERM, sentence, skill);
            }
        }
        List<Mention> mentions = new ArrayList<>();
        for (Mention candidate : candidates) {
            boolean insideLongerSkill = candidates.stream().anyMatch(other -> other.start() <= candidate.start()
                    && candidate.end() <= other.end() && other.end() - other.start() > candidate.end() - candidate.start());
            if (!insideLongerSkill && !isPartOfLongerName(sentence, candidate, candidates)) {
                mentions.add(candidate);
            }
        }
        Matcher anyName = ANY_NAME.matcher(sentence);
        List<Mention> others = new ArrayList<>();
        while (anyName.find()) {
            boolean overlaps = mentions.stream()
                    .anyMatch(mention -> mention.start() < anyName.end() && anyName.start() < mention.end());
            if (!overlaps) {
                others.add(new Mention(anyName.start(), anyName.end(), null));
            }
        }
        mentions.addAll(others);
        mentions.sort(Comparator.comparingInt(Mention::start));
        return mentions;
    }

    private static void addMatches(List<Mention> mentions, Pattern term, String sentence, String skill) {
        Matcher matcher = term.matcher(sentence);
        while (matcher.find()) {
            mentions.add(new Mention(matcher.start(), matcher.end(), skill));
        }
    }

    private static Pattern namePattern(String skill) {
        String name = skill.strip();
        // "Go", "C", "R"처럼 짧은 이름은 일반 단어와 섞이지 않도록 대소문자까지 맞춘다.
        int flags = name.length() <= 2 ? 0 : Pattern.CASE_INSENSITIVE;
        return Pattern.compile("(?<![A-Za-z0-9])(?<![A-Za-z0-9][.-])" + Pattern.quote(name)
                + "(?![A-Za-z0-9+#])(?!\\.[A-Za-z])", flags);
    }

    private static boolean isPartOfLongerName(String sentence, Mention mention, List<Mention> candidates) {
        if (mention.skill().strip().equalsIgnoreCase("SQL")
                && SQL_PRODUCT_PREFIX.matcher(sentence.substring(0, mention.start())).find()) {
            return true;
        }
        Matcher next = NEXT_WORD.matcher(sentence).region(mention.end(), sentence.length());
        return next.lookingAt()
                && !NOT_NAME_WORDS.contains(next.group(1).toLowerCase(Locale.ROOT))
                && candidates.stream().noneMatch(other -> other.start() == next.start(1));
    }

    // 쉼표, "또는" 같은 연결 표현만 사이에 두고 이어진 이름끼리 묶는다.
    private static List<List<Mention>> splitByConnection(String sentence, List<Mention> mentions) {
        List<List<Mention>> result = new ArrayList<>();
        for (Mention mention : mentions) {
            boolean connected = !result.isEmpty() && result.getLast().getLast().end() <= mention.start()
                    && NAME_SEPARATOR.matcher(sentence.substring(result.getLast().getLast().end(), mention.start())).matches();
            if (!connected) {
                result.add(new ArrayList<>());
            }
            result.getLast().add(mention);
        }
        return result;
    }

    private static boolean isChoice(String sentence, List<Mention> names) {
        return gaps(sentence, names).anyMatch(gap -> OR_WORD.matcher(gap).find())
                || choiceEnd(sentence, names) > names.getLast().end();
    }

    private static int choiceEnd(String sentence, List<Mention> names) {
        int end = names.getLast().end();
        Matcher oneOf = ONE_OF_AFTER_NAMES.matcher(sentence.substring(end));
        return oneOf.find() ? end + oneOf.end() : end;
    }

    private static Stream<String> gaps(String sentence, List<Mention> names) {
        List<String> gaps = new ArrayList<>();
        for (int i = 1; i < names.size(); i++) {
            gaps.add(sentence.substring(names.get(i - 1).end(), names.get(i).start()));
        }
        return gaps.stream();
    }

    private static Stream<Integer> markerPositions(String sentence) {
        return CHOICE_MARKER.matcher(sentence).results().map(result -> result.start());
    }

    private static boolean isSlashed(String sentence, Mention mention) {
        return sentence.substring(0, mention.start()).stripTrailing().endsWith("/")
                || sentence.substring(mention.end()).stripLeading().startsWith("/");
    }

    private static List<String> allRequired(List<String> required, List<List<String>> anyOf) {
        return Stream.concat(required.stream(), anyOf.stream().flatMap(List::stream)).toList();
    }

    private static boolean containsName(List<String> skills, String skill) {
        return skills.stream().anyMatch(other -> other.strip().equalsIgnoreCase(skill.strip()));
    }
}
