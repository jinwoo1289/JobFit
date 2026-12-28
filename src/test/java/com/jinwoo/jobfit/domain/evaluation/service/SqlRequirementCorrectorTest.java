package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 공고 문장은 모두 지어낸 것이다.
class SqlRequirementCorrectorTest {

    private final SqlRequirementCorrector corrector = new SqlRequirementCorrector();

    @ParameterizedTest
    @ValueSource(strings = {
            "RDBMS를 다뤄 본 분", "RDB 설계 경험", "관계형 DB 이해", "관계형 데이터베이스 지식",
            "MariaDB 등 rdbms로 서비스를 만들어 본 분", "Relational Database 경험"
    })
    void correct_termInRequiredSection_addsRequiredSql(String sentence) {
        assertSql("[자격요건]\n" + sentence, true, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"우대사항", "주요업무", "[기술 스택]"})
    void correct_termOnlyInOtherSkillSection_addsPreferredSql(String heading) {
        assertSql("자격요건\nGo로 개발해 본 분\n" + heading + "\nRDBMS 튜닝", false, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "RDBMS 운영 경험 우대", "RDBMS 운영 경험자를 우대합니다.", "RDBMS를 알면 좋음", "RDBMS를 써 봤다면 더 좋습니다",
            "(우대) RDBMS 운영 경험"
    })
    void correct_preferredSentenceInRequiredSection_addsPreferredSql(String sentence) {
        assertSql("자격요건\n" + sentence, false, true);
    }

    // 우대 표현은 같은 문장에만 적용한다.
    @Test
    void correct_preferredSentenceFollowsRequiredSentenceOnSameLine_addsRequiredSql() {
        assertSql("자격요건\nRDBMS를 다뤄 본 분. Kafka 경험자 우대", true, false);
    }

    @Test
    void correct_termInBothSections_requiredWins() {
        assertSql("우대사항\nRDBMS 튜닝\n자격요건\nRDBMS 사용 경험", true, false);
    }

    @Test
    void correct_noSectionFound_addsPreferredSql() {
        assertSql("RDBMS를 쓰는 팀에서 함께 일할 분을 찾아요", false, true);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "우대사항\nKafka\n혜택 및 복지\nRDBMS 강의 지원",
            "채용 전형\nRDBMS 과제",
            "자격 및 우대사항\nRDBMS 경험",
            "자격요건\n비관계형 DB 경험",
            "자격요건\nAWS RDS, ARDBX 경험"
    })
    void correct_etcOrCombinedSectionOrDifferentTerm_addsNothing(String description) {
        assertSql(description, false, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SQL", "sql", "RDBMS", "RDB", "RDBMS/SQL"})
    void correct_sqlAlreadyExtracted_returnsUnchanged(String skill) {
        String description = "자격요건\nRDBMS 경험";
        JobRequirementExtraction required = extraction(List.of(skill), List.of(), List.of());
        JobRequirementExtraction anyOf = extraction(List.of(), List.of(List.of(skill, "Redis")), List.of());
        JobRequirementExtraction preferred = extraction(List.of(), List.of(), List.of(skill));

        assertThat(corrector.correct(description, required)).isEqualTo(required);
        assertThat(corrector.correct(description, anyOf)).isEqualTo(anyOf);
        assertThat(corrector.correct(description, preferred)).isEqualTo(preferred);
    }

    // 이름에 SQL이 들어간 다른 기술은 SQL로 보지 않는다.
    @Test
    void correct_specificDatabaseExtracted_stillAddsSqlAndKeepsOthers() {
        JobRequirementExtraction actual = corrector.correct("자격요건\nMySQL 등 RDBMS 경험",
                extraction(List.of("MySQL"), List.of(List.of("Go", "Rust")), List.of("Kafka")));

        assertThat(actual).isEqualTo(
                extraction(List.of("MySQL", "SQL"), List.of(List.of("Go", "Rust")), List.of("Kafka")));
    }

    @Test
    void correct_nullDescription_returnsUnchanged() {
        JobRequirementExtraction original = extraction(List.of("Go"), List.of(), List.of());

        assertThat(corrector.correct(null, original)).isEqualTo(original);
    }

    private void assertSql(String description, boolean required, boolean preferred) {
        JobRequirementExtraction actual = corrector.correct(description,
                extraction(List.of("Go"), List.of(), List.of("Kafka")));

        assertThat(actual.requiredSkills()).isEqualTo(required ? List.of("Go", "SQL") : List.of("Go"));
        assertThat(actual.preferredSkills()).isEqualTo(preferred ? List.of("Kafka", "SQL") : List.of("Kafka"));
    }

    private static JobRequirementExtraction extraction(List<String> required, List<List<String>> anyOf, List<String> preferred) {
        return new JobRequirementExtraction(required, anyOf, preferred, 1, 5, true, List.of(), List.of("SQLD"), null);
    }
}
