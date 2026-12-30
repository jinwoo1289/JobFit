package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.repository.EvaluationReasoningCacheRepository;
import com.jinwoo.jobfit.domain.evaluation.repository.JobRequirementExtractionRepository;
import com.jinwoo.jobfit.domain.evaluation.vo.EvaluationResult;
import com.jinwoo.jobfit.domain.evaluation.vo.EvaluationVerdict;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mockito;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Set;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class EvaluationServiceTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(
            LocalDateTime.of(2026, 8, 6, 0, 0, 0).atZone(ZoneId.systemDefault()).toInstant(),
            ZoneId.systemDefault()
    );

    // JobRequirementExtractor가 LLM 대신 이 표를 참조하도록 FakeLlmClient에 등록한다.
    // (기존 keywords 기반 테스트와 동일한 requiredSkills를 재현해 스킬 점수 기대값을 그대로 유지)
    private static final Map<String, String> REQUIRED_SKILLS_BY_TITLE = Map.ofEntries(
            Map.entry("보안 연구소 솔루션 개발자(신입)", "Python,Django,Docker,Linux,PostgreSQL,Redis,FastAPI,SQL"),
            Map.entry("백엔드 개발자/디자인그룹 경력 및 신입사원 모집", "Python,FastAPI,PostgreSQL,SQLAlchemy,REST API,Git,Linux,React,Next.js"),
            Map.entry("[OCI계열사] OCI정보통신 사내 솔루션 개발 및 기능 개선 담당", "React,Java,Spring Boot,Generative AI,AI Coding Assistant,Jira,Bitbucket,Confluence"),
            Map.entry("Backend Engineer (Agent Platform)", "Python,TypeScript,LLM,AI Agent,MCP,Claude Code,Cursor,PostgreSQL,AWS,Azure,GCP,React,Next.js"),
            Map.entry("[NHN Cloud]스토리지 엔진 개발", "C,C++,Go,Python"),
            Map.entry("신라스테이 호텔분야 신입채용 (더스타팩토리프로그램)", ""),
            Map.entry("[인턴] Product Engineer_Backend (연계형)", "Kotlin,Spring Boot,Spring Batch,QueryDSL,JPA,Node.js,JavaScript(ES6+),Nest.js,TypeORM,Python,PostgreSQL,MySQL,Redis,Apache Kafka,Airflow,AWS,Github,Slack,Jira,Notion"),
            Map.entry("Server Developer(여신)", "Java,Kotlin,Spring Boot,MSA,코어뱅킹,MDD")
    );

    private final JobRequirementExtractor jobRequirementExtractor = new JobRequirementExtractor(
            new FakeLlmClient(REQUIRED_SKILLS_BY_TITLE),
            new JobRequirementParser(),
            new ObjectMapper(),
            neverCachedExtractionRepository()
    );

    // FakeLlmClient는 근거 생성 프롬프트에도 재사용되지만, requiredSkills 스키마를 반환하므로
    // EvaluationReasoning 파싱에는 항상 실패해 규칙 기반 fallback 경로를 타게 된다.
    private final EvaluationService evaluationService = new EvaluationService(
            new RequiredConditionChecker(new JobRequirementParser(), FIXED_CLOCK),
            new ScoreCalculator(new SkillScoreCalculator(new SkillAliasNormalizer()),
                    new ExperienceScoreCalculator(new SkillAliasNormalizer()), new CertificateScoreCalculator()),
            jobRequirementExtractor,
            new EvaluationReasoningGenerator(new FakeLlmClient(REQUIRED_SKILLS_BY_TITLE), new ObjectMapper(),
                    new SkillScoreCalculator(new SkillAliasNormalizer()), new SkillAliasNormalizer(),
                    Mockito.mock(EvaluationReasoningCacheRepository.class))
    );

    @ParameterizedTest(name = "[{index}] {0} - verdict={2}")
    @MethodSource("seedJobPostings")
    void evaluate_seedJobPosting(String companyName, JobPosting jobPosting, EvaluationVerdict expectedVerdict,
                                  double expectedTotalScore, double expectedSkillScore, double expectedExperienceScore) {
        EvaluationResult result = evaluationService.evaluate(userProfile(), skills(), projects(), certificates(), evaluationWeight(), jobPosting);

        assertThat(result.verdict()).isEqualTo(expectedVerdict);
        assertThat(result.totalScore()).isCloseTo(expectedTotalScore, within(0.001));
        assertThat(result.skillScore()).isCloseTo(expectedSkillScore, within(0.001));
        assertThat(result.experienceScore()).isCloseTo(expectedExperienceScore, within(0.001));
        // FakeLlmClient는 preferredSkills/requiredCertificates를 항상 비워 반환하므로 두 점수 모두 0이어야 함
        assertThat(result.preferenceScore()).isEqualTo(0.0);
        assertThat(result.certificateScore()).isEqualTo(0.0);
    }

    @Test
    void evaluate_unfitJobPosting_carriesFailedReasonsButStillExposesRealScores() {
        // 링크알파코리아는 경력 5년 이상 요건 미충족으로 UNFIT이지만,
        // 필수조건과 무관하게 실제 스킬/경험 점수는 그대로 계산되어 노출되어야 함 (totalScore만 0)
        JobPosting jobPosting = jobPostingOf("링크알파코리아");

        EvaluationResult result = evaluationService.evaluate(userProfile(), skills(), projects(), certificates(), evaluationWeight(), jobPosting);

        assertThat(result.verdict()).isEqualTo(EvaluationVerdict.UNFIT);
        assertThat(result.failedReasons()).isNotEmpty();
        assertThat(result.totalScore()).isEqualTo(0.0);
        // requiredSkills에 있던 "LLM"(분야명)과 "AI Agent"(개념어)가 블록리스트로 걸러져 분모가 13→11로 줄어든다.
        assertThat(result.skillScore()).isCloseTo(100.0 / 11, within(0.001));
        assertThat(result.experienceScore()).isCloseTo(100.0 / 11, within(0.001));
    }

    @Test
    void evaluate_shillaHcm_allFourScoresExcluded_returnsInsufficientInfoNotFit() {
        // 신라에이치엠은 필수조건(경력/고용형태/마감/직무카테고리)은 모두 통과하지만, 비교할 기술·경력·
        // 우대·자격증 정보가 전혀 없다. 비교 불가 상태를 FIT으로 단정하면 안 되므로 INSUFFICIENT_INFO여야 한다.
        JobPosting jobPosting = jobPostingOf("신라에이치엠");

        EvaluationResult result = evaluationService.evaluate(userProfile(), skills(), projects(), certificates(), evaluationWeight(), jobPosting);

        assertThat(result.verdict()).isEqualTo(EvaluationVerdict.INSUFFICIENT_INFO);
        assertThat(result.totalScore()).isEqualTo(0.0);
        assertThat(result.skillExcluded()).isTrue();
        assertThat(result.experienceExcluded()).isTrue();
        assertThat(result.preferenceExcluded()).isTrue();
        assertThat(result.certificateExcluded()).isTrue();
        assertThat(result.failedReasons()).isEmpty();
    }

    @Test
    void evaluate_seed8JobPostings_ranksTossBankFirstAmongFitPostings() {
        record Ranked(String companyName, EvaluationResult result) {
        }

        List<Ranked> ranked = seedJobPostings()
                .map(args -> new Ranked(
                        (String) args.get()[0],
                        evaluationService.evaluate(userProfile(), skills(), projects(), certificates(), evaluationWeight(), (JobPosting) args.get()[1])
                ))
                .filter(entry -> entry.result().verdict() == EvaluationVerdict.FIT)
                .sorted(Comparator.comparingDouble((Ranked entry) -> entry.result().totalScore()).reversed())
                .toList();

        assertThat(ranked).isNotEmpty();
        assertThat(ranked.get(0).companyName()).isEqualTo("토스뱅크");
    }

    private JobPosting jobPostingOf(String companyName) {
        return seedJobPostings()
                .filter(args -> args.get()[0].equals(companyName))
                .findFirst()
                .map(args -> (JobPosting) args.get()[1])
                .orElseThrow();
    }

    static Stream<Arguments> seedJobPostings() {
        return Stream.of(
                Arguments.of("위드네트웍스", jobPosting(
                        "보안 연구소 솔루션 개발자(신입)", "신입",
                        "Python,Django,Docker,Linux,PostgreSQL,Redis,FastAPI,SQL",
                        "[주요업무]\n- 백엔드 서비스 개발\n\n[자격요건]\n- 백엔드 개발 경험 보유\n\n[우대사항]\n- 파이썬 웹 프레임워크 사용 경험",
                        // FakeLlmClient는 preferredSkills/requiredCertificates/preferredCertificates를 항상 비워
                        // 반환하므로 preference(20)와 certificate(10) 가중치가 모두 제외되어 skill(40)/experience(30)에
                        // 비례 배분(스케일 100/70)된다.
                        "2026-08-26T23:59:59"
                ), EvaluationVerdict.FIT, 275.0 / 14, 25.0, 12.5),
                Arguments.of("킨코스코리아", jobPosting(
                        "백엔드 개발자/디자인그룹 경력 및 신입사원 모집", "신입/경력 3년 이하",
                        "Python,FastAPI,PostgreSQL,SQLAlchemy,REST API,Git,Linux,React,Next.js",
                        "[담당업무]\n- 사내 업무 시스템 백엔드 개발\n\n[자격요건]\n- 신입 지원 가능, 경력자는 3년 이하\n\n[우대사항]\n- 웹 프레임워크 사용 경험",
                        "2026-08-07T23:59:59"
                ), EvaluationVerdict.FIT, 0.0, 0.0, 0.0),
                Arguments.of("OCI정보통신", jobPosting(
                        "[OCI계열사] OCI정보통신 사내 솔루션 개발 및 기능 개선 담당", "신입/경력 2년 이하",
                        "React,Java,Spring Boot,Generative AI,AI Coding Assistant,Jira,Bitbucket,Confluence",
                        "[업무 내용]\n- 사내 업무 시스템 기능 개발\n\n[자격 및 우대사항]\n- 웹 프론트엔드·백엔드 기초 지식\n- 신입 또는 경력 2년 이하",
                        "2026-09-04T23:59:59"
                        // 협업 도구 "Confluence"는 블록리스트로 걸러져 분모가 8→7로 줄어든다.
                ), EvaluationVerdict.FIT, 200.0 / 7, 200.0 / 7, 200.0 / 7),
                Arguments.of("링크알파코리아", jobPosting(
                        "Backend Engineer (Agent Platform)", "경력 5년 이상(또는 이에 준하는 실력)",
                        "Python,TypeScript,LLM,AI Agent,MCP,Claude Code,Cursor,PostgreSQL,AWS,Azure,GCP,React,Next.js",
                        "[주요업무]\n- AI 에이전트 백엔드 개발\n\n[자격요건]\n- 백엔드 실무 경력 5년 이상(동등한 역량 포함)",
                        "2026-08-15T23:59:59"
                        // requiredSkills의 "LLM"(분야명)과 "AI Agent"(개념어)는 블록리스트로 걸러져 분모가 13→11로 줄어든다.
                ), EvaluationVerdict.UNFIT, 0.0, 100.0 / 11, 100.0 / 11),
                Arguments.of("엔에이치엔클라우드", jobPosting(
                        "[NHN Cloud]스토리지 엔진 개발", "경력무관(신입포함)",
                        "C,C++,Go,Python",
                        "요구사항 상세 미확인 — 목록 정보 기반",
                        "2026-08-15T23:59:59"
                ), EvaluationVerdict.FIT, 0.0, 0.0, 0.0),
                // requiredSkills/preferredSkills/requiredCertificates/preferredCertificates가 모두 비어
                // 기술/경험/우대/자격증 네 항목이 전부 평가 제외되므로 FIT이 아닌 INSUFFICIENT_INFO여야 한다.
                Arguments.of("신라에이치엠", jobPosting(
                        "신라스테이 호텔분야 신입채용 (더스타팩토리프로그램)", "신입/경력",
                        "",
                        "요구사항 상세 미확인 — 목록 정보 기반",
                        "2026-08-10T23:59:59"
                ), EvaluationVerdict.INSUFFICIENT_INFO, 0.0, 0.0, 0.0),
                Arguments.of("누비랩", jobPosting(
                        "[인턴] Product Engineer_Backend (연계형)", "경력무관 / 인턴",
                        "Kotlin,Spring Boot,Spring Batch,QueryDSL,JPA,Node.js,JavaScript(ES6+),Nest.js,TypeORM,Python,PostgreSQL,MySQL,Redis,Apache Kafka,Airflow,AWS,Github,Slack,Jira,Notion",
                        "[주요업무]\n- 제품 백엔드 기능 개발\n\n[자격요건]\n- 경력 제한 없음(인턴)\n\n[기술환경]\n- 백엔드·데이터·클라우드 기술 사용",
                        "2026-08-15T23:59:59"
                        // 협업 도구 "Slack", "Notion"은 블록리스트로 걸러져 분모가 20→18로 줄어든다.
                ), EvaluationVerdict.UNFIT, 0.0, 460.0 / 18, 400.0 / 18),
                Arguments.of("토스뱅크", jobPosting(
                        "Server Developer(여신)", "신입/경력",
                        "Java,Kotlin,Spring Boot,MSA,코어뱅킹,MDD",
                        "[주요업무]\n- 여신 도메인 서버 개발\n\n[자격요건]\n- 별도 연차 조건 없음",
                        "2026-08-15T23:59:59"
                ), EvaluationVerdict.FIT, 820.0 / 21, 260.0 / 6, 200.0 / 6)
        );
    }

    private static List<UserSkill> skills() {
        UserProfile profile = userProfile();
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

    private static List<UserProject> projects() {
        UserProfile profile = userProfile();
        return List.of(
                new UserProject(profile, "HopeTail-BE", "채용 매칭 서비스", List.of("Java", "Spring Boot", "JPA", "Redis", "AWS")),
                new UserProject(profile, "KakaoMCP", "MCP 연동 프로젝트", List.of("Java", "Spring Boot", "Docker"))
        );
    }

    private static List<UserCertificate> certificates() {
        return List.of();
    }

    // 이 테스트의 JobPosting은 저장되지 않은(id=null) 상태이므로, 캐시를 항상 miss로 만들어
    // JobRequirementExtractor가 매번 FakeLlmClient를 거치도록 한다.
    private static JobRequirementExtractionRepository neverCachedExtractionRepository() {
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.empty());
        return repository;
    }

    private static EvaluationWeight evaluationWeight() {
        return new EvaluationWeight(userProfile(), 40, 30, 20, 10);
    }

    private static UserProfile userProfile() {
        return new UserProfile("백엔드 개발자", CareerLevel.NEW_GRADUATE, null, "서울", Set.of(EmploymentType.FULL_TIME));
    }

    private static JobPosting jobPosting(String title, String experienceLevel, String keywords,
                                          String description, String expirationAt) {
        return new JobPosting(
                JobSource.SARAMIN,
                "test-external-id",
                "테스트 회사",
                title,
                "https://example.com",
                "서울",
                experienceLevel,
                "학력무관",
                keywords,
                description,
                CloseType.FIXED_DATE,
                LocalDateTime.parse(expirationAt)
        );
    }
}
