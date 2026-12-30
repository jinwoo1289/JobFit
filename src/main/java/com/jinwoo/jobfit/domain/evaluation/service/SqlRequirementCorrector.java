package com.jinwoo.jobfit.domain.evaluation.service;

import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.jinwoo.jobfit.domain.evaluation.service.JobPostingSectionSplitter.SectionLine;
import com.jinwoo.jobfit.domain.evaluation.vo.JobPostingSection;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;

/**
 * 공고 원문의 "RDBMS", "관계형 DB" 같은 표기를 SQL로 보정한다. 프롬프트가 이 표기를 금지어로 두어
 * LLM 응답에는 흔적이 없으므로 원문을 본다.
 * - 자격요건 섹션이면 필수, 우대·업무·기술스택 섹션이나 섹션을 찾지 못한 부분이면 우대. 둘 다면 필수.
 * - 자격요건 섹션이라도 "~우대", "~면 좋음" 문장이면 우대.
 * - 기타 섹션(복지·전형 등)과 통합 섹션(자격 및 우대사항)의 표기는 넣지 않는다.
 * - SQL이나 RDBMS가 이미 추출돼 있으면 같은 요건을 두 번 세지 않도록 그대로 둔다.
 */
class SqlRequirementCorrector {

    private static final String SQL = "SQL";

    // 아래 세 패턴은 RequiredLevelCorrector도 같은 기준으로 쓴다.
    static final Pattern RELATIONAL_DB_TERM = Pattern.compile(
            "(?<![A-Za-z0-9])RDB(?:MS)?(?![A-Za-z0-9])"
                    + "|(?<!비)(?<!비[\\s-])관계형\\s*(?:DB|데이터\\s*베이스)"
                    + "|(?<!non[\\s-])\\bRelational\\s+(?:Database|DB)",
            Pattern.CASE_INSENSITIVE);
    static final Pattern PREFERRED_SENTENCE = Pattern.compile(
            "우대\\s*(?:함|합니다|해요|드립니다|드려요)?[\\s.!)\\]]*$"
                    + "|면\\s*(?:더욱?\\s*)?좋"
                    + "|^[^\\p{L}\\p{N}]*우대\\s*[)\\]:]");
    static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");

    private final JobPostingSectionSplitter sectionSplitter = new JobPostingSectionSplitter();

    JobRequirementExtraction correct(String description, JobRequirementExtraction extraction) {
        if (hasSql(extraction)) {
            return extraction;
        }
        boolean preferred = false;
        for (SectionLine line : sectionSplitter.split(description)) {
            for (String sentence : SENTENCE_END.split(line.text())) {
                if (!RELATIONAL_DB_TERM.matcher(sentence).find()) {
                    continue;
                }
                if (line.section() == JobPostingSection.ETC || line.section() == JobPostingSection.COMBINED) {
                    continue;
                }
                if (line.section() == JobPostingSection.REQUIRED && !PREFERRED_SENTENCE.matcher(sentence).find()) {
                    return withSkills(extraction, append(extraction.requiredSkills()), extraction.preferredSkills());
                }
                preferred = true;
            }
        }
        return preferred
                ? withSkills(extraction, extraction.requiredSkills(), append(extraction.preferredSkills()))
                : extraction;
    }

    private static boolean hasSql(JobRequirementExtraction extraction) {
        return Stream.concat(
                        extraction.requiredSkillGroups().stream().flatMap(List::stream),
                        extraction.preferredSkills().stream())
                .anyMatch(skill -> skill.strip().equalsIgnoreCase(SQL) || RELATIONAL_DB_TERM.matcher(skill).find());
    }

    private static List<String> append(List<String> skills) {
        return Stream.concat(skills.stream(), Stream.of(SQL)).toList();
    }

    private static JobRequirementExtraction withSkills(JobRequirementExtraction extraction,
                                                       List<String> requiredSkills, List<String> preferredSkills) {
        return new JobRequirementExtraction(
                requiredSkills,
                extraction.requiredAnyOf(),
                preferredSkills,
                extraction.minYears(),
                extraction.maxYears(),
                extraction.newGraduateAllowed(),
                extraction.requiredCertificates(),
                extraction.preferredCertificates(),
                extraction.jobCategory()
        );
    }
}
