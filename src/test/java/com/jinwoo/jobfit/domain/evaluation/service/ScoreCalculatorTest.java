package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.vo.EffectiveWeights;
import com.jinwoo.jobfit.domain.evaluation.vo.JobCategory;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;
import com.jinwoo.jobfit.domain.evaluation.vo.MatchedSkill;
import com.jinwoo.jobfit.domain.evaluation.vo.RequiredSkillMatch;
import com.jinwoo.jobfit.domain.evaluation.vo.ScoreResult;
import com.jinwoo.jobfit.domain.user.entity.CareerLevel;
import com.jinwoo.jobfit.domain.user.entity.EmploymentType;
import com.jinwoo.jobfit.domain.user.entity.EvaluationWeight;
import com.jinwoo.jobfit.domain.user.entity.UserCertificate;
import com.jinwoo.jobfit.domain.user.entity.UserProfile;
import com.jinwoo.jobfit.domain.user.entity.UserProject;
import com.jinwoo.jobfit.domain.user.entity.UserSkill;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class ScoreCalculatorTest {

    private final ScoreCalculator scoreCalculator = new ScoreCalculator(
            new SkillScoreCalculator(new SkillAliasNormalizer()), new ExperienceScoreCalculator(new SkillAliasNormalizer()), new CertificateScoreCalculator());

    @Test
    void calculate_tossBank_combinesAllFourScores() {
        UserProfile profile = profile();
        List<UserSkill> skills = List.of(
                new UserSkill(profile, "Java"),
                new UserSkill(profile, "Kotlin"),
                new UserSkill(profile, "Spring Boot"),
                new UserSkill(profile, "AWS"),
                new UserSkill(profile, "Redis")
        );
        List<UserProject> projects = List.of(
                new UserProject(profile, "HopeTail-BE", "채용 매칭 서비스", List.of("Java", "Spring Boot", "JPA", "Redis", "AWS")),
                new UserProject(profile, "KakaoMCP", "MCP 연동 프로젝트", List.of("Java", "Spring Boot", "Docker"))
        );
        List<UserCertificate> certificates = List.of(
                new UserCertificate(profile, "OPIC", "IH", null)
        );
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of("Java", "Kotlin", "Spring Boot"),
                List.of("AWS", "Redis"),
                null, null, true,
                List.of("OPIC"),
                List.of(),
                JobCategory.BACKEND_DEVELOPMENT
        );

        ScoreResult result = scoreCalculator.calculate(skills, projects, certificates, extraction);

        assertThat(result.skillScore()).isCloseTo(260.0 / 3, within(0.001));
        assertThat(result.experienceScore()).isCloseTo(200.0 / 3, within(0.001));
        assertThat(result.preferenceScore()).isCloseTo(100.0, within(0.001));
        assertThat(result.certificateScore()).isCloseTo(100.0, within(0.001));
    }

    @Test
    void requiredSkillMatch_countsMatchedSkillsAndAttachesProjects() {
        UserProfile profile = profile();
        List<UserSkill> skills = List.of(
                new UserSkill(profile, "Java"),
                new UserSkill(profile, "Kotlin"),
                new UserSkill(profile, "Spring Boot")
        );
        List<UserProject> projects = List.of(
                new UserProject(profile, "HopeTail-BE", "채용 매칭 서비스", List.of("Java", "Spring Boot")),
                new UserProject(profile, "KakaoMCP", "MCP 연동 프로젝트", List.of("Java"))
        );
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of("Java", "Kotlin", "Spring Boot", "Go"),
                List.of(),
                null, null, true,
                List.of(),
                List.of(),
                JobCategory.BACKEND_DEVELOPMENT
        );

        RequiredSkillMatch match = scoreCalculator.requiredSkillMatch(skills, projects, extraction);

        assertThat(match.requiredSkillCount()).isEqualTo(4);
        assertThat(match.matchedSkills()).containsExactly(
                new MatchedSkill("Java", List.of("HopeTail-BE", "KakaoMCP")),
                new MatchedSkill("Kotlin", List.of()),
                new MatchedSkill("Spring Boot", List.of("HopeTail-BE"))
        );
        assertThat(match.missingSkills()).containsExactly("Go");
        // 경험 점수와 같은 기준: 필수 기술이 가장 많이 겹치는 프로젝트(HopeTail-BE)의 2개
        assertThat(match.experienceSkillCount()).isEqualTo(4);
        assertThat(match.experienceMatchedCount()).isEqualTo(2);
    }

    // 파수에이아이(55234023)는 [주요 기술]에 우대 기술 구분이 없어 preferredSkills가 비어 있고, 자격증
    // 요구도 전혀 없는 경우를 가정. preference(20)와 certificate(10) 가중치가 제외되어 skill(40)/experience(30)에
    // 비례 배분된다. 두 값의 비율이 동일하게 배분되므로 결과적으로 skillScore(=experienceScore)와 같아진다.
    @Test
    void calculateTotalScore_pasuAi_emptyPreferredSkillsAndCertificates_redistributesToSkillAndExperience() {
        UserProfile profile = profile();
        List<UserSkill> skills = skills(profile);
        List<UserProject> projects = projects(profile);
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of("Java", "Spring Boot", "RDBMS/SQL", "React.js", "Redux", "TypeScript"),
                List.of(),
                null, null, true,
                List.of(),
                List.of(),
                JobCategory.BACKEND_DEVELOPMENT
        );
        EvaluationWeight weight = new EvaluationWeight(profile, 40, 30, 20, 10);

        ScoreResult scoreResult = scoreCalculator.calculate(skills, projects, List.of(), extraction);
        double totalScore = scoreCalculator.calculateTotalScore(scoreResult, weight);

        assertThat(scoreResult.preferenceExcluded()).isTrue();
        assertThat(scoreResult.certificateExcluded()).isTrue();
        assertThat(totalScore).isCloseTo(100.0 / 3, within(0.001));
    }

    // 원테크스탑(55205788)은 [자격요건]에 기술 요구가 없고 [우대사항]에만 핵심 기술 스택이 있으며, 자격증
    // 요구도 전혀 없는 경우를 가정. skill(40)/experience(30)/certificate(10) 가중치가 모두 제외되어
    // preference(20)만 남아, 총점은 preferenceScore 그대로(가중치 100%)가 된다.
    // 우대 12개 중 Java만 스킬+프로젝트 일치(100) → 분모 상한 5 적용 시 100/5 = 20 (상한 이전 100/12).
    @Test
    void calculateTotalScore_wonTechStop_emptyRequiredSkillsAndCertificates_leavesOnlyPreferenceActive() {
        UserProfile profile = profile();
        List<UserSkill> skills = skills(profile);
        List<UserProject> projects = projects(profile);
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of(),
                List.of("Java", "Python", "Node.js", "NestJS", "Next.js", "React", "JSP", "PostgreSQL", "Oracle", "GCP", "Git", "CI/CD"),
                null, null, true,
                List.of(),
                List.of(),
                JobCategory.FULLSTACK_DEVELOPMENT
        );
        EvaluationWeight weight = new EvaluationWeight(profile, 40, 30, 20, 10);

        ScoreResult scoreResult = scoreCalculator.calculate(skills, projects, List.of(), extraction);
        double totalScore = scoreCalculator.calculateTotalScore(scoreResult, weight);

        assertThat(scoreResult.skillExcluded()).isTrue();
        assertThat(scoreResult.experienceExcluded()).isTrue();
        assertThat(scoreResult.certificateExcluded()).isTrue();
        assertThat(totalScore).isCloseTo(20.0, within(0.001));
    }

    // CJ ENM(55101818)은 [주요업무]/[자격요건]에 구체적 기술명이 없고 [우대사항]에만 "Java"가 언급되며,
    // 자격증 요건은 전혀 없는 경우를 가정. requiredSkills가 비어 skill/experience가 모두 제외되고,
    // 필수·우대 자격증이 모두 비어 certificate도 제외되어, 활성 항목은 preference(20)만 남는다.
    @Test
    void calculateTotalScore_cjEnm_onlyPreferredSkillPresent_excludesSkillExperienceAndCertificate() {
        UserProfile profile = profile();
        List<UserSkill> skills = skills(profile);
        List<UserProject> projects = projects(profile);
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of(),
                List.of("Java"),
                null, null, true,
                List.of(),
                List.of(),
                JobCategory.BACKEND_DEVELOPMENT
        );
        EvaluationWeight weight = new EvaluationWeight(profile, 40, 30, 20, 10);

        ScoreResult scoreResult = scoreCalculator.calculate(skills, projects, List.of(), extraction);
        double totalScore = scoreCalculator.calculateTotalScore(scoreResult, weight);

        assertThat(scoreResult.skillExcluded()).isTrue();
        assertThat(scoreResult.experienceExcluded()).isTrue();
        assertThat(scoreResult.certificateExcluded()).isTrue();
        assertThat(scoreResult.preferenceExcluded()).isFalse();
        // Java는 skills()/projects() 모두에 존재하므로 완전 일치(100점), preference만 활성 상태라 총점도 그대로 100.
        assertThat(totalScore).isCloseTo(100.0, within(0.001));
    }

    // 모든 항목이 평가 제외되면(= 비교 가능한 정보가 전혀 없으면) 재분배할 가중치 자체가 없어 0점을 반환해야 한다.
    @Test
    void calculateTotalScore_allExcluded_returnsZero() {
        UserProfile profile = profile();
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of(), List.of(), null, null, true, List.of(), List.of(), JobCategory.OTHER
        );
        EvaluationWeight weight = new EvaluationWeight(profile, 40, 30, 20, 10);

        ScoreResult scoreResult = scoreCalculator.calculate(List.of(), List.of(), List.of(), extraction);
        double totalScore = scoreCalculator.calculateTotalScore(scoreResult, weight);

        assertThat(scoreResult.allExcluded()).isTrue();
        assertThat(totalScore).isEqualTo(0.0);
    }

    private List<UserSkill> skills(UserProfile profile) {
        return List.of(
                new UserSkill(profile, "Java"),
                new UserSkill(profile, "Spring Boot"),
                new UserSkill(profile, "Kotlin"),
                new UserSkill(profile, "JPA"),
                new UserSkill(profile, "Redis"),
                new UserSkill(profile, "AWS"),
                new UserSkill(profile, "Docker")
        );
    }

    private List<UserProject> projects(UserProfile profile) {
        return List.of(
                new UserProject(profile, "HopeTail-BE", "채용 매칭 서비스", List.of("Java", "Spring Boot", "JPA", "Redis", "AWS")),
                new UserProject(profile, "KakaoMCP", "MCP 연동 프로젝트", List.of("Java", "Spring Boot", "Docker"))
        );
    }

    // 브레인즈컴퍼니(55330482) "Linux 또는 Windows 환경에서의 개발": 그룹 중 Linux만 보유해도 필수 1개 충족으로 계산한다.
    @Test
    void requiredAnyOf_oneMemberHeld_countsGroupAsOneMatchedSkill() {
        UserProfile profile = profile();
        List<UserSkill> skills = List.of(new UserSkill(profile, "Java"), new UserSkill(profile, "Linux"));
        List<UserProject> projects = List.of(
                new UserProject(profile, "JobFit", "공고 적합도 서비스", List.of("Java", "Linux")));
        JobRequirementExtraction extraction = extractionWithAnyOf(List.of("Java"), List.of(List.of("Linux", "Windows")));

        ScoreResult score = scoreCalculator.calculate(skills, projects, List.of(), extraction);
        RequiredSkillMatch match = scoreCalculator.requiredSkillMatch(skills, projects, extraction);

        assertThat(score.skillScore()).isCloseTo(100.0, within(0.001));
        assertThat(score.experienceScore()).isCloseTo(100.0, within(0.001));
        assertThat(match.requiredSkillCount()).isEqualTo(2);
        assertThat(match.matchedSkills()).containsExactly(
                new MatchedSkill("Java", List.of("JobFit")),
                new MatchedSkill("Linux", List.of("JobFit")));
        assertThat(match.missingSkills()).isEmpty();
        assertThat(match.experienceSkillCount()).isEqualTo(2);
        assertThat(match.experienceMatchedCount()).isEqualTo(2);
    }

    // 그룹을 하나도 보유하지 않으면 필수 1개 미충족이며, 보유하지 않은 기술은 "A 또는 B" 하나로 표시한다.
    @Test
    void requiredAnyOf_noMemberHeld_countsGroupAsOneMissingSkillShownAsAlternatives() {
        UserProfile profile = profile();
        List<UserSkill> skills = List.of(new UserSkill(profile, "Java"));
        List<UserProject> projects = List.of(
                new UserProject(profile, "JobFit", "공고 적합도 서비스", List.of("Java")));
        JobRequirementExtraction extraction = extractionWithAnyOf(List.of("Java"), List.of(List.of("Linux", "Windows")));

        ScoreResult score = scoreCalculator.calculate(skills, projects, List.of(), extraction);
        RequiredSkillMatch match = scoreCalculator.requiredSkillMatch(skills, projects, extraction);

        assertThat(score.skillScore()).isCloseTo(50.0, within(0.001));
        assertThat(score.experienceScore()).isCloseTo(50.0, within(0.001));
        assertThat(match.requiredSkillCount()).isEqualTo(2);
        assertThat(match.matchedSkills()).extracting(MatchedSkill::skill).containsExactly("Java");
        assertThat(match.missingSkills()).containsExactly("Linux 또는 Windows");
        assertThat(match.experienceMatchedCount()).isEqualTo(1);
    }

    // 그룹이 없으면 기존과 같이 기술마다 필수 1개로 계산한다. (v5까지 "Linux 또는 Windows"가 각각 필수로 잡히던 결과)
    @Test
    void requiredAnyOf_noGroups_scoresEachRequiredSkillSeparately() {
        UserProfile profile = profile();
        List<UserSkill> skills = List.of(new UserSkill(profile, "Java"), new UserSkill(profile, "Linux"));
        List<UserProject> projects = List.of(
                new UserProject(profile, "JobFit", "공고 적합도 서비스", List.of("Java", "Linux")));
        JobRequirementExtraction extraction = extractionWithAnyOf(List.of("Java", "Linux", "Windows"), List.of());

        ScoreResult score = scoreCalculator.calculate(skills, projects, List.of(), extraction);
        RequiredSkillMatch match = scoreCalculator.requiredSkillMatch(skills, projects, extraction);

        assertThat(score.skillScore()).isCloseTo(200.0 / 3, within(0.001));
        assertThat(score.experienceScore()).isCloseTo(200.0 / 3, within(0.001));
        assertThat(match.requiredSkillCount()).isEqualTo(3);
        assertThat(match.missingSkills()).containsExactly("Windows");
    }

    // 그룹 안의 기술도 별칭 정규화를 거친다. 여러 개를 보유하면 점수가 가장 높은(프로젝트에서 사용한) 기술로 충족 처리한다.
    @Test
    void requiredAnyOf_appliesAliasNormalizationAndPicksBestScoringMember() {
        UserProfile profile = profile();
        List<UserSkill> skills = List.of(
                new UserSkill(profile, "Kotlin"), new UserSkill(profile, "Java"), new UserSkill(profile, "Spring Boot"));
        List<UserProject> projects = List.of(
                new UserProject(profile, "HopeTail-BE", "채용 매칭 서비스", List.of("Java", "Spring Boot")));
        JobRequirementExtraction extraction = extractionWithAnyOf(List.of(),
                List.of(List.of("Kotlin", "Java"), List.of("Django", "Spring Framework")));

        ScoreResult score = scoreCalculator.calculate(skills, projects, List.of(), extraction);
        RequiredSkillMatch match = scoreCalculator.requiredSkillMatch(skills, projects, extraction);

        assertThat(score.skillExcluded()).isFalse();
        assertThat(score.experienceExcluded()).isFalse();
        assertThat(score.skillScore()).isCloseTo(100.0, within(0.001));
        assertThat(match.matchedSkills()).containsExactly(
                new MatchedSkill("Java", List.of("HopeTail-BE")),
                new MatchedSkill("Spring Framework", List.of("HopeTail-BE")));
        assertThat(match.missingSkills()).isEmpty();
    }

    // 필수 0개: 기술·경험은 평가 제외되고 기존 재배분만 적용된다(가중치 이동 없음). 40/30/20/10 → 우대 20·자격증 10을 100으로 환산.
    @Test
    void effectiveWeights_noRequiredSkills_excludesSkillAndExperienceWithoutShift() {
        ScoreResult scoreResult = scoreOf(requiredSkills(0), List.of(List.of("OPIC")));

        EffectiveWeights weights = scoreCalculator.effectiveWeights(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.thinRequired()).isFalse();
        assertWeights(weights, 0, 0, 200.0 / 3, 100.0 / 3);
    }

    // 필수 1개: 기술·경험 가중치 × 1/3, 줄어든 (40+30)×2/3 = 46.7을 우대로 이동한다.
    @Test
    void effectiveWeights_oneRequiredSkill_movesTwoThirdsOfSkillAndExperienceToPreference() {
        ScoreResult scoreResult = scoreOf(requiredSkills(1), List.of(List.of("OPIC")));

        EffectiveWeights weights = scoreCalculator.effectiveWeights(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.thinRequired()).isTrue();
        assertWeights(weights, 40.0 / 3, 10, 20 + 140.0 / 3, 10);
    }

    // 필수 2개(단일 1 + 택1 그룹 1): 기술·경험 가중치 × 2/3, 줄어든 (40+30)×1/3 = 23.3을 우대로 이동한다.
    @Test
    void effectiveWeights_twoRequiredUnitsIncludingAnyOfGroup_movesOneThirdToPreference() {
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of("Java"), List.of(List.of("Linux", "Windows")), List.of("Redis"),
                null, null, true, List.of("OPIC"), List.of(), JobCategory.BACKEND_DEVELOPMENT);
        ScoreResult scoreResult = scoreCalculator.calculate(List.of(new UserSkill(profile(), "Java")), List.of(), List.of(), extraction);

        EffectiveWeights weights = scoreCalculator.effectiveWeights(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.requiredSkillGroupCount()).isEqualTo(2);
        assertThat(scoreResult.thinRequired()).isTrue();
        assertWeights(weights, 80.0 / 3, 20, 20 + 70.0 / 3, 10);
    }

    // 필수가 적어도 하나도 충족하지 못하면 가중치를 이동하지 않는다. 우대만 맞는 공고의 총점이 높아지는 것을 막기 위함.
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void effectiveWeights_thinRequiredWithNoneMet_keepsOriginalWeights(int requiredCount) {
        ScoreResult scoreResult = scoreOf(List.of(), List.of(), requiredSkills(requiredCount), List.of(List.of("OPIC")));

        EffectiveWeights weights = scoreCalculator.effectiveWeights(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.thinRequired()).isFalse();
        assertWeights(weights, 40, 30, 20, 10);
    }

    // 보유 기술에는 없지만 프로젝트에서 쓴 필수 기술이 있으면(경험 점수 > 0) 충족한 것으로 보고 가중치를 이동한다.
    // 미충족으로 보면 그 기술을 보유 기술에 추가하는 순간 경험 가중치가 우대로 옮겨 가 총점이 내려간다.
    @Test
    void effectiveWeights_thinRequiredUsedOnlyInProject_movesWeight() {
        List<UserProject> projects = List.of(new UserProject(profile(), "프로젝트", "설명", List.of("Java")));
        ScoreResult scoreResult = scoreOf(List.of(), projects, requiredSkills(1), List.of(List.of("OPIC")));

        EffectiveWeights weights = scoreCalculator.effectiveWeights(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.skillScore()).isZero();
        assertThat(scoreResult.experienceScore()).isEqualTo(100);
        assertThat(scoreResult.thinRequired()).isTrue();
        assertWeights(weights, 40.0 / 3, 10, 20 + 140.0 / 3, 10);
    }

    // OCI정보통신 형태: 필수 1개 미보유, 우대·자격증 만점. 가중치를 이동하면 76.7점이 되어 상위에 떴다.
    @Test
    void calculateTotalScore_ociShape_noRequiredSkillMet_usesOriginalWeights() {
        UserProfile profile = profile();
        List<UserSkill> skills = List.of(new UserSkill(profile, "Redis"), new UserSkill(profile, "Kafka"));
        List<UserProject> projects = List.of(new UserProject(profile, "프로젝트", "설명", List.of("Redis", "Kafka")));
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of("React"), List.of("Redis", "Kafka"), null, null, true,
                List.of("OPIC"), List.of(), JobCategory.FULLSTACK_DEVELOPMENT);

        ScoreResult scoreResult = scoreCalculator.calculate(
                skills, projects, List.of(new UserCertificate(profile, "OPIC", null, null)), extraction);

        assertThat(scoreResult.preferenceScore()).isEqualTo(100);
        assertThat(scoreResult.certificateScore()).isEqualTo(100);
        assertThat(scoreCalculator.calculateTotalScore(scoreResult, weight40_30_20_10())).isCloseTo(30.0, within(0.001));
    }

    // 필수 3개 이상(브레인즈컴퍼니 55330482: Java, Git, Linux 또는 Windows)은 가중치를 이동하지 않는다.
    @Test
    void effectiveWeights_threeRequiredUnits_keepsOriginalWeights() {
        ScoreResult scoreResult = scoreOf(requiredSkills(3), List.of(List.of("OPIC")));

        EffectiveWeights weights = scoreCalculator.effectiveWeights(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.thinRequired()).isFalse();
        assertWeights(weights, 40, 30, 20, 10);
    }

    // 필수 1개 + 자격증 평가 제외: 이동 후 13.3/10/66.7/0(합 90)을 다시 100으로 환산해도 합계는 100이다.
    @Test
    void effectiveWeights_thinRequiredWithCertificateExcluded_sumsTo100() {
        ScoreResult scoreResult = scoreOf(requiredSkills(1), List.of());

        EffectiveWeights weights = scoreCalculator.effectiveWeights(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.certificateExcluded()).isTrue();
        assertThat(scoreResult.thinRequired()).isTrue();
        double scale = 100.0 / 90;
        assertWeights(weights, 40.0 / 3 * scale, 10 * scale, (20 + 140.0 / 3) * scale, 0);
    }

    // 우대 기술이 없으면 옮겨 받을 항목이 없으므로 필수가 적어도 가중치를 이동하지 않는다.
    @Test
    void effectiveWeights_thinRequiredWithoutPreferredSkills_doesNotShift() {
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of("Java"), List.of(), null, null, true, List.of("OPIC"), List.of(), JobCategory.BACKEND_DEVELOPMENT);
        ScoreResult scoreResult = scoreCalculator.calculate(List.of(), List.of(), List.of(), extraction);

        EffectiveWeights weights = scoreCalculator.effectiveWeights(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.thinRequired()).isFalse();
        assertWeights(weights, 40 / 0.8, 30 / 0.8, 0, 10 / 0.8);
    }

    // 토스페이먼츠(54905826) 형태: 필수 1개(Linux) 보유(60) + 우대 9개 중 Java·Redis·Spring Framework 보유.
    // 우대 점수 300/5 = 60, 가중치 13.3/10/76.7/0(자격증 제외 후 환산) → 총점 = (60×13.3 + 0×10 + 60×76.7)/100.
    @Test
    void calculateTotalScore_tossPaymentsShape_appliesPreferredCapAndWeightShift() {
        UserProfile profile = profile();
        List<UserSkill> skills = List.of(new UserSkill(profile, "Java"), new UserSkill(profile, "Spring Boot"),
                new UserSkill(profile, "Redis"), new UserSkill(profile, "Linux"));
        List<UserProject> projects = List.of(
                new UserProject(profile, "HopeTail-BE", "채용 매칭 서비스", List.of("Java", "Spring Boot", "Redis")));
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                List.of("Linux"),
                List.of("Java", "Kotlin", "Spring Framework", "Kubernetes", "Istio", "Redis", "Kafka", "ELK", "Go"),
                null, null, true, List.of(), List.of(), JobCategory.DEVOPS);

        ScoreResult scoreResult = scoreCalculator.calculate(skills, projects, List.of(), extraction);
        double totalScore = scoreCalculator.calculateTotalScore(scoreResult, weight40_30_20_10());

        assertThat(scoreResult.preferenceScore()).isCloseTo(60.0, within(0.001));
        assertThat(scoreResult.preferredSkillCount()).isEqualTo(9);
        assertThat(scoreResult.preferredMatchedCount()).isEqualTo(3);
        double scale = 100.0 / 90;
        double expected = (60 * 40.0 / 3 * scale + 0 * 10 * scale + 60 * (20 + 140.0 / 3) * scale) / 100;
        assertThat(totalScore).isCloseTo(expected, within(0.001));
    }

    // 첫 번째 필수 기술(Java)만 보유한 프로필로 계산한다.
    private ScoreResult scoreOf(List<String> requiredSkills, List<List<String>> certificates) {
        return scoreOf(List.of(new UserSkill(profile(), "Java")), List.of(), requiredSkills, certificates);
    }

    private ScoreResult scoreOf(List<UserSkill> skills, List<UserProject> projects,
                                List<String> requiredSkills, List<List<String>> certificates) {
        List<String> requiredCertificates = certificates.isEmpty() ? List.of() : certificates.getFirst();
        JobRequirementExtraction extraction = new JobRequirementExtraction(
                requiredSkills, List.of("Redis", "Kafka"), null, null, true,
                requiredCertificates, List.of(), JobCategory.BACKEND_DEVELOPMENT);
        return scoreCalculator.calculate(skills, projects, List.of(), extraction);
    }

    private static List<String> requiredSkills(int count) {
        return List.of("Java", "Spring Boot", "MySQL", "Kotlin").subList(0, count);
    }

    private EvaluationWeight weight40_30_20_10() {
        return new EvaluationWeight(profile(), 40, 30, 20, 10);
    }

    private static void assertWeights(EffectiveWeights weights, double skill, double experience,
                                      double preference, double certificate) {
        assertThat(weights.skill()).isCloseTo(skill, within(0.001));
        assertThat(weights.experience()).isCloseTo(experience, within(0.001));
        assertThat(weights.preference()).isCloseTo(preference, within(0.001));
        assertThat(weights.certificate()).isCloseTo(certificate, within(0.001));
        assertThat(weights.sum()).isCloseTo(100.0, within(0.001));
    }

    private static JobRequirementExtraction extractionWithAnyOf(List<String> requiredSkills, List<List<String>> requiredAnyOf) {
        return new JobRequirementExtraction(
                requiredSkills,
                requiredAnyOf,
                List.of(),
                null, null, true,
                List.of(),
                List.of(),
                JobCategory.BACKEND_DEVELOPMENT
        );
    }

    private UserProfile profile() {
        return new UserProfile("백엔드 개발자", CareerLevel.NEW_GRADUATE, null, "서울", Set.of(EmploymentType.FULL_TIME));
    }
}
