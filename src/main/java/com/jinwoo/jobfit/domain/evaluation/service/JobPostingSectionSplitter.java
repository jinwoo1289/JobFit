package com.jinwoo.jobfit.domain.evaluation.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection;

/**
 * 공고 본문을 줄 단위로 나누고, 각 줄이 어느 섹션에 있는지 붙인다.
 * 본문 문장을 제목으로 잘못 보지 않도록 제목 이름이 줄 전체일 때만 제목으로 인정한다.
 * 제목과 내용이 한 줄에 있으면 "[자격요건] 내용", "자격요건: 내용" 형태만 나눈다.
 * 종류를 알 수 없는 소제목은 바로 위 섹션을 이어받는다. 단, 기술스택은 짧은 목록이라
 * 줄 전체가 대괄호인 모르는 제목이 나오면 끝난 것으로 보고 UNKNOWN으로 바꾼다.
 * 대괄호가 없는 모르는 제목은 본문과 구별할 수 없어 항상 이어받는다.
 */
class JobPostingSectionSplitter {

    /** heading이 true면 섹션을 시작한 제목 줄이다. text는 앞뒤 공백을 뺀 원문이다. */
    record SectionLine(JobPostingSection section, boolean heading, String text) {
    }

    private record HeadingRule(JobPostingSection section, Pattern pattern) {
    }

    private static final String REQUIRED_NAMES =
            "자격요건|자격조건|자격사항|지원자격|지원요건|응시자격|필수자격|필수요건|필수조건|필수사항|필요기술|필요지식";
    private static final String PREFERRED_NAMES = "우대사항|우대요건|우대조건|우대자격|가점사항";
    private static final String DUTY_NAMES = "주요업무|담당업무|수행업무|직무내용|직무수행내용|업무내용|하는일";
    private static final String TECH_STACK_NAMES = "기술스택|기술stack|tech(?:nology)?stack|사용기술|주요기술|기술환경|개발환경";
    private static final String ETC_NAMES =
            "혜택및복지|복지및혜택|혜택|복지|복리후생|채용전형|채용절차|전형절차|전형방법|전형일정|접수방법|지원방법"
                    + "|제출서류|근무조건|근무환경|근무지|회사소개|기업소개|팀소개|유의사항|기타사항|직업기초능력";
    private static final String JOINER = "(?:및|/|·|,|&|과|와)";

    // 공백을 없앤 제목 전체와 비교한다. 통합 제목은 필수·우대 이름을 모두 담고 있어 먼저 확인한다.
    private static final List<HeadingRule> EXACT_RULES = List.of(
            rule(JobPostingSection.COMBINED,
                    "(?:자격|" + REQUIRED_NAMES + ")" + JOINER + "(?:우대|" + PREFERRED_NAMES + ")"),
            rule(JobPostingSection.PREFERRED, "우대|" + PREFERRED_NAMES),
            // "필요 역량 (우대사항)"처럼 괄호로 우대임을 밝힌 제목. 앞부분을 제목 이름으로 한정해 "Kafka 경험 (우대사항)" 같은 본문과 구별한다.
            rule(JobPostingSection.PREFERRED,
                    "(?:필요역량|요구역량|" + REQUIRED_NAMES + ")\\((?:우대|" + PREFERRED_NAMES + ")\\)"),
            rule(JobPostingSection.REQUIRED, REQUIRED_NAMES),
            rule(JobPostingSection.DUTY, DUTY_NAMES),
            rule(JobPostingSection.TECH_STACK, "(?:우리팀|저희팀)?(?:의)?(?:" + TECH_STACK_NAMES + ")"),
            rule(JobPostingSection.ETC, ETC_NAMES)
    );

    // 줄 전체가 대괄호인 제목은 본문일 가능성이 낮아, "[이런 분을 환영해요(우대 조건)]"처럼 이름이 일부만 들어 있어도 인정한다.
    private static final List<HeadingRule> BRACKET_RULES = List.of(
            rule(JobPostingSection.COMBINED,
                    ".*(?:자격|" + REQUIRED_NAMES + ")" + JOINER + "우대.*"),
            rule(JobPostingSection.PREFERRED, ".*(?:우대|가점사항).*"),
            rule(JobPostingSection.REQUIRED, ".*(?:" + REQUIRED_NAMES + ").*"),
            rule(JobPostingSection.DUTY, ".*(?:" + DUTY_NAMES + ").*"),
            rule(JobPostingSection.TECH_STACK, ".*(?:" + TECH_STACK_NAMES + ").*")
    );

    // 제목 앞의 기호("■", "▶", "•" 등). 대괄호와 글자는 남긴다.
    private static final String LEADING_SYMBOLS = "^[^\\p{L}\\p{N}\\[【(]+";
    private static final Pattern BRACKET_LINE = Pattern.compile("[\\[【]([^\\]】]+)[\\]】]\\s*[:：]?\\s*(.*)");
    private static final Pattern COLON_LINE = Pattern.compile("([^:：]+)[:：]\\s*(.*)");
    private static final Pattern WHITESPACE = Pattern.compile("(?U)\\s+");

    List<SectionLine> split(String description) {
        if (description == null || description.isBlank()) {
            return List.of();
        }
        List<SectionLine> lines = new ArrayList<>();
        JobPostingSection current = JobPostingSection.UNKNOWN;
        for (String rawLine : description.lines().toList()) {
            String line = rawLine.strip();
            if (line.isEmpty()) {
                continue;
            }
            Heading heading = findHeading(line);
            if (heading == null && current == JobPostingSection.TECH_STACK && isBracketOnly(line)) {
                heading = new Heading(JobPostingSection.UNKNOWN, "");
            }
            if (heading == null) {
                lines.add(new SectionLine(current, false, line));
                continue;
            }
            current = heading.section();
            String title = line.substring(0, line.length() - heading.body().length()).strip();
            lines.add(new SectionLine(current, true, title));
            if (!heading.body().isEmpty()) {
                lines.add(new SectionLine(current, false, heading.body()));
            }
        }
        return lines;
    }

    private record Heading(JobPostingSection section, String body) {
    }

    private static Heading findHeading(String line) {
        String text = line.replaceFirst(LEADING_SYMBOLS, "");
        Matcher bracket = BRACKET_LINE.matcher(text);
        if (bracket.matches()) {
            String body = bracket.group(2);
            JobPostingSection section = match(EXACT_RULES, bracket.group(1));
            if (section == null && body.isEmpty()) {
                section = match(BRACKET_RULES, bracket.group(1));
            }
            return section == null ? null : new Heading(section, body);
        }
        JobPostingSection section = match(EXACT_RULES, text);
        if (section != null) {
            return new Heading(section, "");
        }
        Matcher colon = COLON_LINE.matcher(text);
        if (colon.matches()) {
            section = match(EXACT_RULES, colon.group(1));
            return section == null ? null : new Heading(section, colon.group(2));
        }
        return null;
    }

    private static boolean isBracketOnly(String line) {
        Matcher bracket = BRACKET_LINE.matcher(line.replaceFirst(LEADING_SYMBOLS, ""));
        return bracket.matches() && bracket.group(2).isEmpty();
    }

    private static JobPostingSection match(List<HeadingRule> rules, String title) {
        String compact = WHITESPACE.matcher(title).replaceAll("");
        return rules.stream()
                .filter(rule -> rule.pattern().matcher(compact).matches())
                .map(HeadingRule::section)
                .findFirst()
                .orElse(null);
    }

    private static HeadingRule rule(JobPostingSection section, String regex) {
        return new HeadingRule(section, Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
    }
}
