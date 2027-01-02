package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.client.LlmClient;
import com.jinwoo.jobfit.domain.evaluation.repository.EvaluationReasoningCacheRepository;
import com.jinwoo.jobfit.domain.evaluation.repository.JobRequirementExtractionRepository;
import com.jinwoo.jobfit.domain.evaluation.vo.EvaluationResult;
import com.jinwoo.jobfit.domain.evaluation.vo.EvaluationVerdict;
import com.jinwoo.jobfit.domain.evaluation.vo.ExtractionAttempt;
import com.jinwoo.jobfit.domain.evaluation.vo.JobCategory;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import com.jinwoo.jobfit.domain.user.entity.CareerLevel;
import com.jinwoo.jobfit.domain.user.entity.EmploymentType;
import com.jinwoo.jobfit.domain.user.entity.EvaluationWeight;
import com.jinwoo.jobfit.domain.user.entity.UserCertificate;
import com.jinwoo.jobfit.domain.user.entity.UserProfile;
import com.jinwoo.jobfit.domain.user.entity.UserProject;
import com.jinwoo.jobfit.domain.user.entity.UserSkill;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * 판정·점수 로직이 어떤 입력에서도 지켜야 하는 규칙(불변식)을 고정 시드로 만든 공고·프로필 조합으로 검사한다.
 *
 * 규칙 1) 같은 입력이면 판정·점수·근거가 같다. 기술 목록의 순서를 섞어도 같다(근거의 나열 순서만 다른 경우는 세어서 출력만 한다).
 * 규칙 2) 직무 카테고리가 null이라는 이유만으로 UNFIT이 되지 않는다. OTHER는 UNFIT이다.
 * 규칙 3) 다른 조건이 같을 때 보유 기술을 추가하면 점수도 판정 등급도 나빠지지 않는다.
 *
 * 추출 결과는 직접 만들어 넣고 근거는 규칙 기반만 쓰므로 LLM을 호출하지 않는다(호출하면 예외).
 * 범위 밖: 요건 추출, LLM이 쓰는 checkPoints, 근거 캐시.
 */
class JudgmentInvariantTest {

    private static final int CASES = 2_000;
    private static final long SEED = 20261227L;
    private static final double EPSILON = 1e-9;
    private static final int MAX_SHOWN_FAILURES = 3;

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 27, 12, 0);
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC);

    private static final List<String> SKILLS = List.of(
            "Java", "Kotlin", "Spring", "Spring Boot", "Spring Framework", "API", "REST API", "SQL", "RDBMS", "NoSQL",
            "MySQL", "PostgreSQL", "Redis", "MongoDB", "Generative AI", "Claude Code", "GitHub Copilot", "Cursor",
            "Docker", "Linux", "Windows", "AWS", "React", "Python", "java ", "DOCKER");
    // 공고 표기와 글자는 다르지만 같은 기술로 매칭되어야 하는 보유 기술
    private static final Map<String, List<String>> ALIAS_SKILLS = Map.of(
            "Spring", List.of("Spring Boot", "Spring Framework"),
            "Spring Boot", List.of("Spring", "Spring Framework"),
            "Spring Framework", List.of("Spring", "Spring Boot"),
            "API", List.of("REST API"),
            "REST API", List.of("API"),
            "SQL", List.of("MySQL", "PostgreSQL"),
            "RDBMS", List.of("MySQL", "PostgreSQL"),
            "NoSQL", List.of("Redis", "MongoDB"),
            "Generative AI", List.of("Claude Code", "GitHub Copilot", "Cursor"));
    private static final List<String> CERTIFICATES = List.of("정보처리기사", "SQLD", "OPIC");

    private final EvaluationService service = newService();

    @Test
    void rule1_repeatedEvaluation_returnsSameResult() {
        Failures failures = new Failures();
        Stats stats = new Stats();
        for (Case c : cases()) {
            Entities entities = Entities.of(c);
            EvaluationResult first = evaluate(service, c, entities);
            EvaluationResult sameObjects = evaluate(service, c, entities);
            EvaluationResult rebuilt = evaluate(newService(), c, Entities.of(c));

            stats.count(first);
            if (!first.equals(sameObjects)) {
                failures.add("같은 객체로 다시 평가한 결과가 다름", c, first, sameObjects);
            } else if (!first.equals(rebuilt)) {
                failures.add("같은 값으로 새로 만든 입력의 결과가 다름", c, first, rebuilt);
            }
        }
        stats.print("규칙1 반복");
        failures.assertNone();
    }

    @Test
    void rule1_shuffledSkillLists_returnsSameResult() {
        assertOrderIndependent("규칙1 목록 순서", (c, random) -> c
                .withSkills(shuffled(c.skills(), random))
                .withProjects(c.projects().stream()
                        .map(p -> new Project(p.name(), shuffled(p.techStack(), random))).toList())
                .withExtraction(withLists(c.extraction(),
                        shuffled(c.extraction().requiredSkills(), random),
                        shuffled(c.extraction().requiredAnyOf(), random),
                        shuffled(c.extraction().preferredSkills(), random))));
    }

    // 택1 그룹("Linux 또는 Windows") 안의 순서만 섞는다. 위 검사와 원인이 섞이지 않게 나눴다.
    @Test
    void rule1_shuffledAnyOfMembers_returnsSameResult() {
        assertOrderIndependent("규칙1 택1 그룹 안 순서", (c, random) -> c
                .withExtraction(withLists(c.extraction(),
                        c.extraction().requiredSkills(),
                        c.extraction().requiredAnyOf().stream().map(group -> shuffled(group, random)).toList(),
                        c.extraction().preferredSkills())));
    }

    @Test
    void rule2_nullCategoryAloneIsNotUnfit_andOtherIsUnfit() {
        Failures failures = new Failures();
        Stats stats = new Stats();
        for (Case c : cases()) {
            EvaluationResult withNull = evaluate(c.withCategory(null));
            EvaluationResult withBackend = evaluate(c.withCategory(JobCategory.BACKEND_DEVELOPMENT));
            EvaluationResult withOther = evaluate(c.withCategory(JobCategory.OTHER));

            stats.count(withNull);
            // 직무가 맞는 공고와 비교해 판정·사유가 같으면, null 때문에 생긴 UNFIT은 없다.
            if (withNull.verdict() != withBackend.verdict()
                    || !withNull.failedReasons().equals(withBackend.failedReasons())) {
                failures.add("카테고리 null과 BACKEND_DEVELOPMENT의 판정·사유가 다름", c, withBackend, withNull);
            }
            if (withOther.verdict() != EvaluationVerdict.UNFIT
                    || withOther.failedReasons().stream().noneMatch(reason -> reason.contains("OTHER"))) {
                failures.add("카테고리 OTHER인데 UNFIT이 아니거나 OTHER 사유가 없음", c, withNull, withOther);
            }
        }
        stats.print("규칙2 (null 기준)");
        failures.assertNone();
        assertThat(stats.fit).as("null 카테고리로 FIT인 케이스 수").isGreaterThan(CASES / 10);
    }

    @Test
    void rule3_addingSkill_neverLowersScoreOrVerdict() {
        Random random = new Random(SEED + 1);
        Failures failures = new Failures();
        Stats stats = new Stats();
        int raised = 0;
        int totalRaised = 0;
        int zeroToOne = 0;
        int zeroToOneRaised = 0;
        int preferredOnly = 0;
        int preferredOnlyRaised = 0;
        int insufficient = 0;
        int boundary = 0;
        int aliasRaised = 0;

        for (Case original : cases()) {
            // 5개 중 1개는 보유 기술 0개에서 시작한다(생성기에서 우연히 0개인 경우와 별도로 보장).
            Case c = original.index() % 5 == 0 ? original.withSkills(List.of()) : original;
            String added = skillToAdd(c, random);
            List<String> moreSkills = new ArrayList<>(c.skills());
            moreSkills.add(random.nextInt(moreSkills.size() + 1), added);

            EvaluationResult before = evaluate(c);
            EvaluationResult after = evaluate(c.withSkills(moreSkills));

            if (rank(after.verdict()) < rank(before.verdict())) {
                failures.add("기술 '%s' 추가 후 판정 등급이 나빠짐".formatted(added), c, before, after);
            }
            if (lowered(before.totalScore(), after.totalScore())
                    || lowered(before.skillScore(), after.skillScore())
                    || lowered(before.experienceScore(), after.experienceScore())
                    || lowered(before.preferenceScore(), after.preferenceScore())
                    || lowered(before.certificateScore(), after.certificateScore())) {
                failures.add("기술 '%s' 추가 후 점수가 내려감".formatted(added), c, before, after);
            }

            stats.count(before);
            boolean itemRaised = after.skillScore() > before.skillScore() + EPSILON
                    || after.preferenceScore() > before.preferenceScore() + EPSILON;
            JobRequirementExtraction e = c.extraction();
            boolean onlyPreferred = !e.hasRequiredSkills() && !e.preferredSkills().isEmpty();
            // INSUFFICIENT_INFO 경계의 양쪽: 비교할 기준이 0개인 공고(INSUFFICIENT_INFO)와 1개뿐인 공고(FIT).
            int criteria = e.requiredSkillGroups().size() + e.preferredSkills().size()
                    + e.requiredCertificates().size() + e.preferredCertificates().size();
            raised += itemRaised ? 1 : 0;
            totalRaised += after.totalScore() > before.totalScore() + EPSILON ? 1 : 0;
            zeroToOne += c.skills().isEmpty() ? 1 : 0;
            zeroToOneRaised += c.skills().isEmpty() && itemRaised ? 1 : 0;
            preferredOnly += onlyPreferred ? 1 : 0;
            preferredOnlyRaised += onlyPreferred && itemRaised ? 1 : 0;
            insufficient += before.verdict() == EvaluationVerdict.INSUFFICIENT_INFO ? 1 : 0;
            boundary += criteria == 1 && before.verdict() == EvaluationVerdict.FIT ? 1 : 0;
            aliasRaised += itemRaised && targets(e).noneMatch(t -> t.trim().equalsIgnoreCase(added.trim())) ? 1 : 0;
        }

        stats.print("규칙3 (추가 전 기준)");
        System.out.printf("[불변식] 규칙3 상세: 항목 점수 오름=%d, 총점 오름=%d, 기술 0→1개=%d(오름 %d), 우대만 있는 공고=%d(오름 %d), "
                        + "INSUFFICIENT_INFO=%d, 기준 1개뿐인 FIT=%d, 별칭으로 오름=%d%n",
                raised, totalRaised, zeroToOne, zeroToOneRaised, preferredOnly, preferredOnlyRaised,
                insufficient, boundary, aliasRaised);
        failures.assertNone();
        // 아래 경우가 충분히 섞이지 않으면 통과해도 의미가 없으므로 함께 확인한다.
        assertThat(stats.fit).as("FIT 케이스 수").isGreaterThan(CASES / 10);
        assertThat(totalRaised).as("총점이 오른 케이스 수").isGreaterThan(CASES / 20);
        assertThat(zeroToOneRaised).as("기술 0→1개로 점수가 오른 케이스 수").isGreaterThan(20);
        assertThat(preferredOnlyRaised).as("우대만 있는 공고에서 점수가 오른 케이스 수").isGreaterThan(20);
        assertThat(insufficient).as("INSUFFICIENT_INFO 케이스 수").isGreaterThan(20);
        assertThat(boundary).as("비교 기준이 하나뿐인 FIT 케이스 수").isGreaterThan(20);
        assertThat(aliasRaised).as("별칭 매칭으로 점수가 오른 케이스 수").isGreaterThan(20);
    }

    // 필수가 1~2개인 공고는 필수를 하나라도 충족하면 기술·경험 가중치 일부를 우대로 옮긴다.
    // 가중치가 바뀌는 0개 충족 → 1개 이상 충족 경계만 모아 총점이 내려가지 않는지 본다.
    @Test
    void rule3_thinRequiredFromNoneToSomeMet_neverLowersScore() {
        SkillAliasNormalizer normalizer = new SkillAliasNormalizer();
        Random random = new Random(SEED + 3);
        Failures failures = new Failures();
        int crossed = 0;
        int weightChanged = 0;
        int usedOnlyInProject = 0;

        for (Case original : cases()) {
            List<String> units = sample(SKILLS, 1 + random.nextInt(2), random);
            boolean lastIsAnyOf = random.nextInt(3) == 0;
            JobRequirementExtraction extraction = withLists(original.extraction(),
                    lastIsAnyOf ? units.subList(1, units.size()) : units,
                    lastIsAnyOf ? List.of(List.of(units.getFirst(), pick(SKILLS, random))) : List.of(),
                    sample(SKILLS, 1 + random.nextInt(8), random));
            // "SQL", "NoSQL" 같은 범주형 표기는 그 이름이 아니라 MySQL, Redis 같은 구체 기술을 보유해야 충족된다.
            String requiredSkill = pick(units, random);
            String added = normalizer.isCategoryAlias(normalizer.normalize(requiredSkill))
                    ? pick(categoryMembers(requiredSkill), random) : requiredSkill;
            // 절반은 추가할 기술을 프로젝트에서는 이미 쓴 상태로 만든다(보유 기술에만 빠져 있음).
            List<Project> projects = new ArrayList<>(original.projects());
            if (original.index() % 2 == 0) {
                projects.add(new Project("필수 기술을 쓴 프로젝트", List.of(added)));
            }
            List<String> unrelatedSkills = original.skills().stream()
                    .filter(skill -> extraction.requiredSkillGroups().stream().flatMap(List::stream)
                            .noneMatch(target -> normalizer.matches(
                                    normalizer.normalize(target), Set.of(normalizer.normalize(skill)))))
                    .toList();
            Case c = original.withExtraction(extraction).withProjects(projects).withSkills(unrelatedSkills);
            List<String> moreSkills = new ArrayList<>(unrelatedSkills);
            moreSkills.add(added);

            EvaluationResult before = evaluate(c);
            EvaluationResult after = evaluate(c.withSkills(moreSkills));

            if (before.verdict() != EvaluationVerdict.FIT) {
                continue;
            }
            assertThat(before.skillMatch().matchedSkills()).as("추가 전 충족한 필수 기술").isEmpty();
            assertThat(after.skillMatch().matchedSkills()).as("추가 후 충족한 필수 기술").isNotEmpty();
            crossed++;
            weightChanged += before.thinRequired() != after.thinRequired() ? 1 : 0;
            usedOnlyInProject += before.experienceScore() > 0 ? 1 : 0;
            if (after.verdict() != EvaluationVerdict.FIT || lowered(before.totalScore(), after.totalScore())) {
                failures.add("필수 기술 '%s' 추가로 0개 → 1개 이상 충족이 됐는데 총점이 내려감".formatted(added), c, before, after);
            }
        }

        System.out.printf("[불변식] 규칙3 필수 0→1 경계: FIT=%d, 가중치가 바뀜=%d, 프로젝트에서만 쓴 상태였음=%d%n",
                crossed, weightChanged, usedOnlyInProject);
        failures.assertNone();
        assertThat(weightChanged).as("경계에서 가중치가 바뀐 케이스 수").isGreaterThan(100);
        assertThat(usedOnlyInProject).as("프로젝트에서만 쓴 필수 기술을 추가한 케이스 수").isGreaterThan(100);
    }

    // ---- 규칙 1 순서 비교 ----

    private interface Shuffle {
        Case apply(Case c, Random random);
    }

    private void assertOrderIndependent(String label, Shuffle shuffle) {
        Random random = new Random(SEED + 2);
        Failures failures = new Failures();
        Stats stats = new Stats();
        int inputChanged = 0;
        int orderOnly = 0;
        int verdictOrScoreChanged = 0;
        String orderOnlyExample = null;
        for (Case c : cases()) {
            Case shuffled = shuffle.apply(c, random);
            EvaluationResult before = evaluate(c);
            EvaluationResult after = evaluate(shuffled);
            stats.count(before);
            inputChanged += c.equals(shuffled) ? 0 : 1;
            if (before.equals(after)) {
                continue;
            }
            if (sortedEvidence(before).equals(sortedEvidence(after))) {
                orderOnly++;
                if (orderOnlyExample == null) {
                    orderOnlyExample = "케이스 #%d%n  전: %s%n  후: %s".formatted(c.index(), before.reasoning(), after.reasoning());
                }
            } else {
                verdictOrScoreChanged += verdictAndScores(before).equals(verdictAndScores(after)) ? 0 : 1;
                failures.add("목록 순서만 섞었는데 판정·점수·근거 내용이 달라짐\n  섞은 공고: " + shuffled.extraction()
                        + "\n  섞은 보유 기술: " + shuffled.skills(), c, before, after);
            }
        }
        stats.print(label);
        System.out.printf("[불변식] %s: 순서가 실제로 바뀐 입력=%d, 근거 나열 순서만 다름=%d, 내용이 다름=%d (그중 판정·점수가 다름=%d)%n%s%n",
                label, inputChanged, orderOnly, failures.count(), verdictOrScoreChanged, orderOnlyExample == null ? "" : orderOnlyExample);
        failures.assertNone();
        assertThat(inputChanged).as("순서가 실제로 바뀐 케이스 수").isGreaterThan(CASES / 10);
    }

    private static List<Object> verdictAndScores(EvaluationResult r) {
        return List.of(r.verdict(), r.totalScore(), r.skillScore(), r.experienceScore(), r.preferenceScore(), r.certificateScore());
    }

    // 나열 순서만 없앤 결과. 점수는 정수 합의 평균이라 순서에 따른 오차가 없어 그대로 비교한다.
    private static List<Object> sortedEvidence(EvaluationResult r) {
        return Arrays.asList(
                r.verdict(), r.failedReasons(), r.notices(), r.expired(), r.thinRequired(),
                r.totalScore(), r.skillScore(), r.experienceScore(), r.preferenceScore(), r.certificateScore(),
                r.skillExcluded(), r.experienceExcluded(), r.preferenceExcluded(), r.certificateExcluded(),
                r.preferredSkillCount(), r.preferredMatchedCount(),
                r.skillMatch().requiredSkillCount(), r.skillMatch().experienceSkillCount(), r.skillMatch().experienceMatchedCount(),
                r.skillMatch().matchedSkills().stream().map(Object::toString).sorted().toList(),
                sortedGaps(r.skillMatch().missingSkills(), ""),
                r.reasoning().matchedPoints().stream().sorted().toList(),
                sortedGaps(r.reasoning().gapPoints(), " 미보유"),
                r.reasoning().checkPoints());
    }

    // "A 또는 B 미보유"와 "B 또는 A 미보유"는 나열 순서만 다른 것으로 본다.
    private static List<String> sortedGaps(List<String> gaps, String suffix) {
        return gaps.stream()
                .map(gap -> Stream.of(gap.substring(0, gap.length() - suffix.length())
                                .split(SkillScoreCalculator.ANY_OF_DELIMITER))
                        .sorted().collect(Collectors.joining("|")))
                .sorted()
                .toList();
    }

    // ---- 규칙 3 보조 ----

    private static int rank(EvaluationVerdict verdict) {
        return switch (verdict) {
            case UNFIT -> 0;
            case INSUFFICIENT_INFO -> 1;
            case FIT -> 2;
        };
    }

    private static boolean lowered(double before, double after) {
        return after < before - EPSILON;
    }

    private static Stream<String> targets(JobRequirementExtraction e) {
        return Stream.concat(e.requiredSkillGroups().stream().flatMap(List::stream), e.preferredSkills().stream());
    }

    // 공고가 요구하는 기술, 그 별칭, 무관한 기술(이미 가진 기술의 중복 포함)을 섞어 고른다.
    private static String skillToAdd(Case c, Random random) {
        List<String> targets = targets(c.extraction()).toList();
        if (targets.isEmpty() || random.nextInt(10) < 3) {
            return pick(SKILLS, random);
        }
        String target = pick(targets, random);
        List<String> aliases = ALIAS_SKILLS.get(target);
        return aliases != null && random.nextInt(10) < 7 ? pick(aliases, random) : target;
    }

    private static List<String> categoryMembers(String category) {
        return ALIAS_SKILLS.get(category.equals("RDBMS") ? "SQL" : category);
    }

    // ---- 입력 생성 ----

    private static List<Case> cases() {
        Random random = new Random(SEED);
        List<Case> cases = new ArrayList<>();
        for (int i = 0; i < CASES; i++) {
            cases.add(randomCase(i, random));
        }
        return cases;
    }

    private static Case randomCase(int index, Random random) {
        // 필수 조건을 모두 무작위로 뽑으면 대부분 UNFIT이라 총점을 비교할 수 없다. 절반 넘게는 필수 조건을 통과하도록 만든다.
        boolean eligible = random.nextInt(10) < 6;
        String title = eligible ? "서버 개발자" : pick(List.of("서버 개발자", "[인턴] 백엔드 개발"), random);
        String experienceLevel = eligible ? "신입/경력"
                : pick(Arrays.asList("신입", "신입/경력 3년 이하", "경력 5년 이상", "경력", "경력무관", "", null), random);
        LocalDateTime expirationAt = eligible ? NOW.plusDays(random.nextInt(30))
                : pick(Arrays.asList(null, NOW, NOW.minusSeconds(1), NOW.minusDays(3), NOW.plusDays(3)), random);
        Integer minYears = eligible ? null : pick(Arrays.asList(null, 0, 1, 3, 5), random);
        Integer maxYears = eligible ? null : pick(Arrays.asList(null, 0, 2, 5), random);
        JobCategory category = eligible
                ? pick(Arrays.asList(null, JobCategory.BACKEND_DEVELOPMENT, JobCategory.IT_GENERAL), random)
                : pick(Stream.concat(Stream.of((JobCategory) null), Stream.of(JobCategory.values())).toList(), random);

        // 공고 모양: 0 = 비교할 기준 없음, 1 = 우대 기술만, 2 = 기준이 하나뿐, 그 외 = 자유 조합
        int shape = random.nextInt(8);
        List<String> required = List.of();
        List<List<String>> anyOf = List.of();
        List<String> preferred = List.of();
        List<String> requiredCertificates = List.of();
        List<String> preferredCertificates = List.of();
        if (shape == 1) {
            preferred = sample(SKILLS, 1 + random.nextInt(8), random);
        } else if (shape == 2) {
            int kind = random.nextInt(3);
            required = kind == 0 ? sample(SKILLS, 1, random) : List.of();
            anyOf = kind == 1 ? List.of(sample(SKILLS, 2, random)) : List.of();
            preferred = kind == 2 ? sample(SKILLS, 1, random) : List.of();
        } else if (shape > 2) {
            required = sample(SKILLS, random.nextInt(6), random);
            anyOf = Stream.generate(() -> sample(SKILLS, 2 + random.nextInt(2), random)).limit(random.nextInt(3)).toList();
            preferred = sample(SKILLS, random.nextInt(8), random);
            requiredCertificates = sample(CERTIFICATES, random.nextInt(2), random);
            preferredCertificates = sample(CERTIFICATES, random.nextInt(3), random);
        }
        JobRequirementExtraction extraction = new JobRequirementExtraction(required, anyOf, preferred, minYears, maxYears,
                random.nextBoolean(), requiredCertificates, preferredCertificates, category);

        List<Project> projects = new ArrayList<>();
        int projectCount = random.nextInt(4);
        for (int i = 0; i < projectCount; i++) {
            projects.add(new Project("프로젝트" + (i + 1), sample(SKILLS, random.nextInt(6), random)));
        }
        return new Case(index, title, experienceLevel, expirationAt, extraction,
                eligible ? "백엔드 개발자" : pick(List.of("백엔드 개발자", "마케팅 기획자"), random),
                pick(List.of(CareerLevel.values()), random),
                pick(Arrays.asList(null, 0, 2, 7), random),
                eligible ? List.of() : sample(List.of(EmploymentType.values()), random.nextInt(4), random),
                sample(SKILLS, random.nextInt(8), random),
                projects,
                sample(CERTIFICATES, random.nextInt(3), random),
                randomWeights(random));
    }

    private static Weights randomWeights(Random random) {
        if (random.nextBoolean()) {
            return pick(List.of(new Weights(40, 30, 20, 10), new Weights(100, 0, 0, 0), new Weights(0, 0, 100, 0),
                    new Weights(0, 0, 0, 100), new Weights(0, 50, 50, 0)), random);
        }
        int[] cuts = {random.nextInt(101), random.nextInt(101), random.nextInt(101)};
        Arrays.sort(cuts);
        return new Weights(cuts[0], cuts[1] - cuts[0], cuts[2] - cuts[1], 100 - cuts[2]);
    }

    private static <T> T pick(List<T> values, Random random) {
        return values.get(random.nextInt(values.size()));
    }

    private static <T> List<T> sample(List<T> values, int count, Random random) {
        return shuffled(values, random).subList(0, count);
    }

    private static <T> List<T> shuffled(List<T> values, Random random) {
        List<T> copy = new ArrayList<>(values);
        Collections.shuffle(copy, random);
        return copy;
    }

    private static JobRequirementExtraction withLists(JobRequirementExtraction e, List<String> required,
                                                      List<List<String>> anyOf, List<String> preferred) {
        return new JobRequirementExtraction(required, anyOf, preferred, e.minYears(), e.maxYears(), e.newGraduateAllowed(),
                e.requiredCertificates(), e.preferredCertificates(), e.jobCategory());
    }

    private record Project(String name, List<String> techStack) {
    }

    private record Weights(int skill, int experience, int preference, int certificate) {
    }

    private record Case(int index, String title, String experienceLevel, LocalDateTime expirationAt,
                        JobRequirementExtraction extraction, String desiredJob, CareerLevel careerLevel,
                        Integer yearsOfExperience, List<EmploymentType> employmentTypes, List<String> skills,
                        List<Project> projects, List<String> certificates, Weights weights) {

        Case withSkills(List<String> newSkills) {
            return new Case(index, title, experienceLevel, expirationAt, extraction, desiredJob, careerLevel,
                    yearsOfExperience, employmentTypes, newSkills, projects, certificates, weights);
        }

        Case withProjects(List<Project> newProjects) {
            return new Case(index, title, experienceLevel, expirationAt, extraction, desiredJob, careerLevel,
                    yearsOfExperience, employmentTypes, skills, newProjects, certificates, weights);
        }

        Case withExtraction(JobRequirementExtraction newExtraction) {
            return new Case(index, title, experienceLevel, expirationAt, newExtraction, desiredJob, careerLevel,
                    yearsOfExperience, employmentTypes, skills, projects, certificates, weights);
        }

        Case withCategory(JobCategory category) {
            JobRequirementExtraction e = extraction;
            return withExtraction(new JobRequirementExtraction(e.requiredSkills(), e.requiredAnyOf(), e.preferredSkills(),
                    e.minYears(), e.maxYears(), e.newGraduateAllowed(), e.requiredCertificates(),
                    e.preferredCertificates(), category));
        }

        String describe() {
            return """
                      공고: 제목=%s, 경력=%s, 마감=%s
                      추출: %s
                      프로필: 희망직무=%s, %s, 연차=%s, 고용형태=%s
                      보유 기술: %s
                      프로젝트: %s
                      자격증: %s, 가중치: %s""".formatted(title, experienceLevel, expirationAt, extraction, desiredJob,
                    careerLevel, yearsOfExperience, employmentTypes, skills, projects, certificates, weights).indent(2);
        }
    }

    // ---- 평가 실행 ----

    private record Entities(UserProfile profile, List<UserSkill> skills, List<UserProject> projects,
                            List<UserCertificate> certificates, EvaluationWeight weight, JobPosting posting) {
        static Entities of(Case c) {
            UserProfile profile = new UserProfile(c.desiredJob(), c.careerLevel(), c.yearsOfExperience(), "서울", c.employmentTypes());
            Weights w = c.weights();
            return new Entities(profile,
                    c.skills().stream().map(name -> new UserSkill(profile, name)).toList(),
                    c.projects().stream().map(p -> new UserProject(profile, p.name(), "설명", p.techStack())).toList(),
                    c.certificates().stream().map(name -> new UserCertificate(profile, name, null, null)).toList(),
                    new EvaluationWeight(profile, w.skill(), w.experience(), w.preference(), w.certificate()),
                    new JobPosting(JobSource.SARAMIN, "case-" + c.index(), "테스트 회사", c.title(), "https://example.com",
                            "서울", c.experienceLevel(), "학력무관", "", "", CloseType.FIXED_DATE, c.expirationAt()));
        }
    }

    private EvaluationResult evaluate(Case c) {
        return evaluate(service, c, Entities.of(c));
    }

    private EvaluationResult evaluate(EvaluationService target, Case c, Entities e) {
        StubExtractor.current = c.extraction();
        return target.evaluateWithoutCache(e.profile(), e.skills(), e.projects(), e.certificates(), e.weight(), e.posting())
                .result();
    }

    private static EvaluationService newService() {
        SkillAliasNormalizer normalizer = new SkillAliasNormalizer();
        SkillScoreCalculator skillScoreCalculator = new SkillScoreCalculator(normalizer);
        return new EvaluationService(
                new RequiredConditionChecker(new JobRequirementParser(), FIXED_CLOCK),
                new ScoreCalculator(skillScoreCalculator, new ExperienceScoreCalculator(normalizer), new CertificateScoreCalculator()),
                new StubExtractor(),
                new EvaluationReasoningGenerator(NO_LLM, new ObjectMapper(), skillScoreCalculator, normalizer,
                        Mockito.mock(EvaluationReasoningCacheRepository.class)));
    }

    private static final LlmClient NO_LLM = (systemPrompt, userPrompt) -> {
        throw new IllegalStateException("불변식 테스트는 LLM을 호출하면 안 된다");
    };

    // 추출 대신 케이스의 추출 결과를 그대로 돌려준다.
    private static class StubExtractor extends JobRequirementExtractor {
        private static JobRequirementExtraction current;

        StubExtractor() {
            super(NO_LLM, new JobRequirementParser(), new ObjectMapper(), Mockito.mock(JobRequirementExtractionRepository.class));
        }

        @Override
        public ExtractionAttempt extractWithoutCache(JobPosting jobPosting) {
            return ExtractionAttempt.success(current);
        }
    }

    // ---- 집계·실패 메시지 ----

    private static class Stats {
        private int fit;
        private int unfit;
        private int insufficient;

        void count(EvaluationResult result) {
            switch (result.verdict()) {
                case FIT -> fit++;
                case UNFIT -> unfit++;
                case INSUFFICIENT_INFO -> insufficient++;
            }
        }

        void print(String label) {
            System.out.printf("[불변식] %s: 조합=%d, FIT=%d, UNFIT=%d, INSUFFICIENT_INFO=%d%n",
                    label, fit + unfit + insufficient, fit, unfit, insufficient);
        }
    }

    // 깨진 입력을 모두 모은 뒤, 읽기 쉽도록 가장 짧은 입력부터 보여 준다.
    private static class Failures {
        private final List<String> messages = new ArrayList<>();

        void add(String rule, Case c, EvaluationResult before, EvaluationResult after) {
            messages.add("케이스 #%d (시드 %d): %s%n%s  결과 A: %s%n  결과 B: %s"
                    .formatted(c.index(), SEED, rule, c.describe(), before, after));
        }

        int count() {
            return messages.size();
        }

        void assertNone() {
            if (messages.isEmpty()) {
                return;
            }
            fail("규칙 위반 %d건 (짧은 입력부터 최대 %d건 표시)%n%n%s".formatted(messages.size(), MAX_SHOWN_FAILURES,
                    messages.stream().sorted(Comparator.comparingInt(String::length)).limit(MAX_SHOWN_FAILURES)
                            .collect(Collectors.joining("\n\n"))));
        }
    }
}
