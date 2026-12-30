package com.jinwoo.jobfit.domain.evaluation.service;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;

import static org.assertj.core.api.Assertions.assertThat;

class RequiredLevelCorrectorTest {

    private final RequiredLevelCorrector corrector = new RequiredLevelCorrector();

    @ParameterizedTest
    @ValueSource(strings = {
            "[자격요건]\n- Java로 서버를 만들어 본 분",
            "[필요기술]\nJava",
            "[필요지식] Java 문법",
            "우대사항\nJava 튜닝\n자격요건\nJava 17 사용 경험",
            "자격요건\nKotlin 경험자 우대\nJava를 다뤄 본 분"
    })
    void correct_preferredSkillInRequiredSection_promotes(String description) {
        assertPromoted(description, "Java");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "자격요건\nJava 경험자 우대",
            "자격요건\nJava를 알면 더 좋습니다",
            "자격요건\nJava (입사 후 학습 가능)",
            "자격요건\n업무에 따라 학습할 기술: Java",
            "자격요건\n웹 서버 개발 경험 (Java, Go 등 어떤 스택이든 무관)",
            "우대사항\nJava 능숙자",
            "[우대]\nJava 지식 보유자\nJava 개발 가능자",
            "주요업무\nJava 서버 개발",
            "[기술스택]\nJava",
            "혜택 및 복지\nJava 강의 지원",
            "Java로 함께 개발할 분을 찾아요"
    })
    void correct_notRequiredByText_staysPreferred(String description) {
        assertUnchanged(description, "Java");
    }

    @ParameterizedTest
    @CsvSource({
            "Java 기초 지식 보유자, true",
            "Java 개발 가능자, true",
            "Java로 개발이 가능한 분, true",
            "Java에 대한 이해, true",
            "Java 활용 경험자, false",
            "Java 지식 보유자 우대, false",
            "Java, false"
    })
    void correct_combinedSection_promotesOnlyDemandingSentence(String sentence, boolean promoted) {
        String description = "자격 및 우대사항\n- " + sentence;
        if (promoted) {
            assertPromoted(description, "Java");
        } else {
            assertUnchanged(description, "Java");
        }
    }

    // --- [신입]/[경력] ---

    @ParameterizedTest
    @ValueSource(strings = {
            "[자격요건]\n[신입]\n- 학사 이상\n[경력]\n- Java 개발 4년 이상",
            "[자격요건]\n[경력]\n- Java 개발 4년 이상\n[신입]\n- 학사 이상",
            "[자격요건]\n* 신입\n- 학사 이상\n* 경력\n- Java 개발 4년 이상",
            "[자격요건 - 신입]\n- 학사 이상\n[자격요건 - 경력]\n- Java 개발 4년 이상",
            "[자격요건]\n[신입] 학사 이상\n[경력] Java 개발 4년 이상"
    })
    void correct_onlyUnderCareerWithNewGraduateCounterpart_staysPreferred(String description) {
        assertUnchanged(description, "Java");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            // 신입 조건이 없으면 나뉜 공고가 아니다.
            "[자격요건]\n[경력]\n- Java 개발 4년 이상",
            "[자격요건 - 경력]\n- Java 개발 4년 이상",
            "* 경력\n- 3년 이상\n* 자격요건\n- Java 개발 경험",
            // 신입은 우대 섹션에만 있어 같은 섹션이 아니다.
            "[자격요건]\n[경력]\n- Java 개발 4년 이상\n[우대사항]\n[신입]\n- 자격증 소지자",
            // 다음 소제목이 나오면 경력 범위가 끝난다.
            "[자격요건]\n* 신입\n- 학사 이상\n* 경력\n- 3년 이상\n* 자격요건\n- Java 개발 경험",
            "[자격요건]\n[신입]\n- 학사 이상\n[경력]\n- 3년 이상\n[공통]\n- Java 개발 경험",
            "[자격요건]\n[신입]\n- 학사 이상\n[경력]\n- 3년 이상\n[함께할 분]\n- Java 개발 경험",
            // 한 줄에 적은 경력 조건은 그 줄에만 적용한다.
            "[자격요건]\n신입: 가능\n경력: 3년 이상\n- Java 개발 경험",
            "[자격요건]\n[신입]\n- Java 문법\n[경력]\n- Java 개발 4년 이상"
    })
    void correct_notCareerOnly_promotes(String description) {
        assertPromoted(description, "Java");
    }

    // --- 이름 찾기 ---

    @ParameterizedTest
    @CsvSource({
            "Spring, Spring Boot 개발 경험", "Spring, Spring-Boot 개발 경험", "Claude, Claude Code 사용 경험",
            "React, React Native 앱 개발", "SQL, SQL Server 운영", "SQL, MS SQL 운영", "SQL, MySQL 운영",
            "Java, JavaScript 개발", "C, C++ 개발", "C, C# 개발", "C, Objective-C 개발", "Node, Node.js 개발", "Go, go-live 경험",
            "React, 리액트 개발"
    })
    void correct_partOfLongerName_staysPreferred(String skill, String sentence) {
        assertUnchanged("자격요건\n" + sentence, skill);
    }

    @ParameterizedTest
    @CsvSource({
            "Spring, Spring Framework 개발 경험", "C, C언어 개발", "C++, C++ 개발", "Java, -Java 개발", "Node.js, node.js 개발",
            "Spring Boot, spring boot 개발", "SQL, RDBMS 설계", "SQL, 관계형 데이터베이스 이해", "Java, Java(8 이상) 개발"
    })
    void correct_wholeName_promotes(String skill, String sentence) {
        assertPromoted("자격요건\n" + sentence, skill);
    }

    // 합치기 전 이름(EC2 등)만 원문에 있어도 AWS로 알아본다.
    @ParameterizedTest
    @ValueSource(strings = {
            "EC2, S3 운영 경험", "AWS EC2 운영 경험", "Amazon SQS 사용 경험", "AWS Lambda 개발", "AWS(EC2, RDS) 운영", "ECS 또는 EKS 운영 경험"
    })
    void correct_awsServiceInText_promotesAws(String sentence) {
        assertPromoted("자격요건\n" + sentence, "AWS");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Lambda 표현식 이해", "SNS 운영 경험", "Amazon Linux 운영", "EC2 운영 경험 우대", "EC2/GCE 운영"})
    void correct_notAwsRequirement_staysPreferred(String sentence) {
        assertUnchanged("자격요건\n" + sentence, "AWS");
    }

    @Test
    void correct_awsServiceOrOtherCloud_addsGroup() {
        assertCorrected("자격요건\nEC2 또는 GCP 운영 경험",
                extraction(List.of(), List.of(), List.of("AWS", "GCP")),
                extraction(List.of(), List.of(List.of("AWS", "GCP")), List.of()));
    }

    @Test
    void correct_shortAndLongNameBothExtracted_promotesOnlyMentionedOne() {
        assertCorrected("자격요건\nSpring Boot, Java Kafka 경험",
                extraction(List.of(), List.of(), List.of("Spring", "Spring Boot", "Java", "Kafka")),
                extraction(List.of("Spring Boot", "Java", "Kafka"), List.of(), List.of("Spring")));
    }

    // --- 택1 ---

    @ParameterizedTest
    @ValueSource(strings = {
            "Java 또는 Kotlin 개발 경험", "Java 혹은 Kotlin", "Java, Kotlin 중 하나 이상", "Java(또는 Kotlin) 개발",
            "Java or Kotlin", "Java와 Kotlin 중 한 가지 이상의 언어",
            "Java나 Kotlin 개발 경험", "Java이나 Kotlin 개발 경험", "Java나 Kotlin 중 하나 이상"
    })
    void correct_choice_addsGroup(String sentence) {
        assertCorrected("자격요건\n" + sentence,
                extraction(List.of("Go"), List.of(), List.of("Java", "Kafka", "Kotlin")),
                extraction(List.of("Go"), List.of(List.of("Java", "Kotlin")), List.of("Kafka")));
    }

    @Test
    void correct_choiceInCombinedDemandingSentence_addsGroup() {
        assertCorrected("자격 및 우대사항\nJava 또는 Kotlin 개발 가능자",
                extraction(List.of(), List.of(), List.of("Java", "Kotlin")),
                extraction(List.of(), List.of(List.of("Java", "Kotlin")), List.of()));
    }

    @Test
    void correct_choiceFollowedByOtherSkill_promotesOtherSkillAlone() {
        assertCorrected("자격요건\nJava 또는 Kotlin 개발 경험, Docker 사용 경험",
                extraction(List.of(), List.of(), List.of("Java", "Kotlin", "Docker")),
                extraction(List.of("Docker"), List.of(List.of("Java", "Kotlin")), List.of()));
    }

    // LLM이 한쪽만 필수로 뽑았으면 단독 필수에서 빼고 그룹으로 묶는다.
    @Test
    void correct_choiceWithOneSideRequired_movesItIntoGroup() {
        assertCorrected("자격요건\nJava 또는 Kotlin 개발 경험",
                extraction(List.of("Java", "Go"), List.of(), List.of("Kotlin")),
                extraction(List.of("Go"), List.of(List.of("Java", "Kotlin")), List.of()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Java 필수", "Java/Spring 개발"})
    void correct_choiceButOneSideRequiredAlone_keepsBothAsIs(String sentence) {
        JobRequirementExtraction original = extraction(List.of("Java"), List.of(), List.of("Kotlin"));

        assertCorrected("자격요건\nJava 또는 Kotlin 개발 경험\n" + sentence, original, original);
    }

    @Test
    void correct_choiceExtendsExistingGroup() {
        assertCorrected("자격요건\nJava, Kotlin 또는 Go 개발 경험",
                extraction(List.of(), List.of(List.of("Java", "Kotlin")), List.of("Go")),
                extraction(List.of(), List.of(List.of("Java", "Kotlin", "Go")), List.of()));
    }

    // 나머지 선택지를 모르면 단독 필수도 그룹도 만들지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {
            "Java 또는 Kotlin 개발 경험", "Java 또는 이에 준하는 언어 경험", "Java, Kotlin 중 하나 이상", "다음 중 하나 이상: Java",
            "Java(Spring) 또는 Kotlin(Ktor) 경험", "Java나 Kotlin 개발 경험", "Java나 다른 언어 경험"
    })
    void correct_choiceOnlyPartlyExtracted_staysPreferred(String sentence) {
        assertUnchanged("자격요건\n" + sentence, "Java");
    }

    // 기술명이 아닌 말에 붙은 "나"는 택1로 보지 않는다.
    @Test
    void correct_particleAfterOtherWord_promotes() {
        assertPromoted("자격요건\nJava로 API나 배치를 만들어 본 분", "Java");
    }

    // "A/B"는 택1인지 둘 다인지 정하지 않아 올리지 않는다.
    @ParameterizedTest
    @ValueSource(strings = {"Java/Kotlin 개발", "Kotlin / Java 개발", "Java/Kotlin 또는 Go 개발", "Java/Kotlin 중 하나 이상"})
    void correct_slash_staysPreferred(String sentence) {
        JobRequirementExtraction original = extraction(List.of(), List.of(), List.of("Java", "Kotlin", "Go"));

        assertCorrected("자격요건\n" + sentence, original, original);
    }

    @Test
    void correct_slashButAloneInOtherSentence_promotes() {
        assertPromoted("자격요건\nJava/Kotlin 개발\nJava 필수", "Java");
    }

    // --- 그 밖 ---

    @Test
    void correct_alreadyRequired_returnsUnchanged() {
        JobRequirementExtraction original = extraction(List.of("Java"), List.of(List.of("Go", "Rust")), List.of("java", "Go"));

        assertCorrected("자격요건\nJava, Go", original, original);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void correct_blankDescription_returnsUnchanged(String description) {
        assertUnchanged(description, "Java");
    }

    @Test
    void correct_nullDescription_returnsUnchanged() {
        assertUnchanged(null, "Java");
    }

    private void assertPromoted(String description, String skill) {
        assertCorrected(description, extraction(List.of("Rust"), List.of(), List.of("Kafka", skill)),
                extraction(List.of("Rust", skill), List.of(), List.of("Kafka")));
    }

    private void assertUnchanged(String description, String skill) {
        JobRequirementExtraction original = extraction(List.of("Rust"), List.of(), List.of("Kafka", skill));
        assertCorrected(description, original, original);
    }

    // 캐시를 읽을 때도 다시 보정하므로 두 번 적용해도 결과가 같아야 한다.
    private void assertCorrected(String description, JobRequirementExtraction original, JobRequirementExtraction expected) {
        JobRequirementExtraction actual = corrector.correct(description, original);

        assertThat(actual).isEqualTo(expected);
        assertThat(corrector.correct(description, actual)).isEqualTo(expected);
    }

    private static JobRequirementExtraction extraction(List<String> required, List<List<String>> anyOf, List<String> preferred) {
        return new JobRequirementExtraction(required, anyOf, preferred, 1, 5, true, List.of(), List.of("SQLD"), null);
    }
}
