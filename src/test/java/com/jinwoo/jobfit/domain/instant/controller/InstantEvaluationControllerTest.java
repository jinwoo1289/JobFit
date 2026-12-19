package com.jinwoo.jobfit.domain.instant.controller;

import com.jinwoo.jobfit.domain.evaluation.client.JsonSchemaFormat;
import com.jinwoo.jobfit.domain.evaluation.client.LlmClient;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmTimeoutException;
import com.jinwoo.jobfit.domain.evaluation.repository.EvaluationReasoningCacheRepository;
import com.jinwoo.jobfit.domain.evaluation.repository.JobRequirementExtractionRepository;
import com.jinwoo.jobfit.domain.instant.service.InstantEvaluationRateLimiter;
import com.jinwoo.jobfit.domain.job.repository.JobPostingRepository;
import com.jinwoo.jobfit.domain.user.repository.EvaluationWeightRepository;
import com.jinwoo.jobfit.domain.user.repository.JobApplicationRepository;
import com.jinwoo.jobfit.domain.user.repository.UserCertificateRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProfileRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProjectRepository;
import com.jinwoo.jobfit.domain.user.repository.UserSkillRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Answers;
import org.mockito.Mockito;
import org.mockito.invocation.Invocation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 즉석 평가 전체 경로(검증 → 호출 상한 → 추출 → 판정)를 실제 스프링 컨텍스트로 확인한다. LLM은 목으로 대체한다.
 * 리포지토리는 스파이로 감싸 저장·삭제 호출이 한 번도 없는지 본다.
 * 호출 상한은 컨텍스트 안에서 상태를 유지하므로 테스트마다 다른 IP(X-Forwarded-For)를 쓴다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InstantEvaluationControllerTest {

    private static final AtomicInteger IP_SEQUENCE = new AtomicInteger(1);

    private static final String EXTRACTION_RESPONSE = """
            {"requiredSkills": ["Java", "Spring Boot"], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
            """;

    @Autowired
    private MockMvc mockMvc;

    // 서비스가 부르는 태그 오버로드(default 메서드)가 스텁·검증 대상인 complete로 이어지도록 default 메서드는 실제로 실행한다.
    @MockitoBean(answers = Answers.CALLS_REAL_METHODS)
    private LlmClient llmClient;

    @MockitoSpyBean
    private JobPostingRepository jobPostingRepository;
    @MockitoSpyBean
    private JobRequirementExtractionRepository jobRequirementExtractionRepository;
    @MockitoSpyBean
    private EvaluationReasoningCacheRepository evaluationReasoningCacheRepository;
    @MockitoSpyBean
    private UserProfileRepository userProfileRepository;
    @MockitoSpyBean
    private UserSkillRepository userSkillRepository;
    @MockitoSpyBean
    private UserProjectRepository userProjectRepository;
    @MockitoSpyBean
    private UserCertificateRepository userCertificateRepository;
    @MockitoSpyBean
    private EvaluationWeightRepository evaluationWeightRepository;
    @MockitoSpyBean
    private JobApplicationRepository jobApplicationRepository;

    private String clientIp;

    @BeforeEach
    void setUp() {
        // 기동 시 시드 로더 등이 남긴 호출 기록은 이 테스트와 무관하므로 지운다.
        Mockito.clearInvocations(allRepositories().toArray());
        clientIp = "198.51.100." + IP_SEQUENCE.getAndIncrement();
    }

    @Test
    void evaluate_success_callsLlmOnceForExtractionOnly_andWritesNothing() throws Exception {
        when(llmClient.complete(anyString(), anyString(), any(JsonSchemaFormat.class))).thenReturn(EXTRACTION_RESPONSE);
        long[] before = tableCounts();

        perform(requestBody("신입", "NEW_GRADUATE", "x".repeat(100)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evaluation.verdict").value("FIT"))
                .andExpect(jsonPath("$.evaluation.requiredSkillCount").value(2))
                .andExpect(jsonPath("$.evaluation.matchedSkillCount").value(1))
                .andExpect(jsonPath("$.evaluation.jobPostingId").doesNotExist())
                .andExpect(jsonPath("$.evaluation.originalUrl").value("https://example.com/jobs/1"))
                .andExpect(jsonPath("$.evaluation.reasoning.matchedPoints").isNotEmpty())
                .andExpect(jsonPath("$.evaluation.reasoning.checkPoints").isEmpty())
                .andExpect(jsonPath("$.extractionFallback").value(false))
                .andExpect(jsonPath("$.fallbackReason").doesNotExist());

        // 추출 1회만. 근거 생성(스키마 없는 complete)은 즉석 평가에서 호출하지 않는다.
        verify(llmClient, times(1)).complete(anyString(), anyString(), any(JsonSchemaFormat.class));
        verify(llmClient, never()).complete(anyString(), anyString());
        assertNoWrites();
        assertThat(tableCounts()).isEqualTo(before);
    }

    @Test
    void evaluate_extractionFails_fallsBackToRegexWithFlag_andJudgesCareerFromExperienceLevel() throws Exception {
        when(llmClient.complete(anyString(), anyString(), any(JsonSchemaFormat.class)))
                .thenThrow(new IllegalStateException("OpenAI 500"));

        perform(requestBody("경력 3년 이상", "NEW_GRADUATE", "Java 서버 개발"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extractionFallback").value(true))
                .andExpect(jsonPath("$.fallbackReason").value("LLM_ERROR"))
                .andExpect(jsonPath("$.evaluation.verdict").value("UNFIT"))
                .andExpect(jsonPath("$.evaluation.failedReasons[0]").value("경력 3년 이상 요구, 신입 지원 불가"));

        verify(llmClient, times(1)).complete(anyString(), anyString(), any(JsonSchemaFormat.class));
        verify(llmClient, never()).complete(anyString(), anyString());
        assertNoWrites();
    }

    @Test
    void evaluate_extractionTimesOut_respondsOkWithTimeoutReason() throws Exception {
        when(llmClient.complete(anyString(), anyString(), any(JsonSchemaFormat.class)))
                .thenThrow(new LlmTimeoutException("OpenAI 호출 시간을 초과했습니다(connect/read 타임아웃)", null));

        perform(requestBody(null, "NEW_GRADUATE", "Java 서버 개발"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extractionFallback").value(true))
                .andExpect(jsonPath("$.fallbackReason").value("TIMEOUT"))
                .andExpect(jsonPath("$.evaluation.verdict").exists());

        assertNoWrites();
    }

    @Test
    void evaluate_overPerIpDailyLimit_responds429WithMessage_andSkipsLlm() throws Exception {
        when(llmClient.complete(anyString(), anyString(), any(JsonSchemaFormat.class))).thenReturn(EXTRACTION_RESPONSE);
        for (int i = 0; i < InstantEvaluationRateLimiter.PER_IP_DAILY_LIMIT; i++) {
            perform(requestBody("신입", "NEW_GRADUATE", "Java")).andExpect(status().isOk());
        }
        Mockito.clearInvocations(llmClient);

        perform(requestBody("신입", "NEW_GRADUATE", "Java"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.message").value("오늘 즉석 평가 횟수(10회)를 모두 썼어요. 내일 다시 시도해 주세요."));

        verify(llmClient, never()).complete(anyString(), anyString(), any(JsonSchemaFormat.class));
    }

    @Test
    void evaluate_descriptionOverMaxLength_responds400_andSkipsLlm() throws Exception {
        perform(requestBody("신입", "NEW_GRADUATE", "가".repeat(10_001)))
                .andExpect(status().isBadRequest());

        verify(llmClient, never()).complete(anyString(), anyString(), any(JsonSchemaFormat.class));
    }

    @Test
    void evaluate_nonHttpUrl_responds400() throws Exception {
        String body = requestBody("신입", "NEW_GRADUATE", "Java").replace("https://example.com/jobs/1", "javascript:alert(1)");

        mockMvc.perform(post("/api/instant-evaluations")
                        .header("X-Forwarded-For", clientIp)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    private ResultActions perform(String body) throws Exception {
        return mockMvc.perform(post("/api/instant-evaluations")
                .header("X-Forwarded-For", clientIp)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String requestBody(String experienceLevel, String careerLevel, String description) {
        String experienceLevelJson = experienceLevel == null ? "null" : "\"" + experienceLevel + "\"";
        return """
                {
                  "originalUrl": "https://example.com/jobs/1",
                  "companyName": "테스트 회사",
                  "title": "백엔드 개발자",
                  "experienceLevel": %s,
                  "description": "%s",
                  "profile": {
                    "desiredJob": "백엔드 개발자",
                    "careerLevel": "%s",
                    "yearsOfExperience": 0,
                    "desiredLocation": null,
                    "employmentTypes": [],
                    "skills": ["Java"],
                    "projects": [{"projectName": "JobFit", "description": "공고 적합도 평가", "techStack": ["Java"]}],
                    "certificates": []
                  },
                  "weights": {"skillWeight": 40, "experienceWeight": 30, "preferenceWeight": 20, "certificateWeight": 10}
                }
                """.formatted(experienceLevelJson, description, careerLevel);
    }

    private List<Object> allRepositories() {
        return List.of(jobPostingRepository, jobRequirementExtractionRepository, evaluationReasoningCacheRepository,
                userProfileRepository, userSkillRepository, userProjectRepository, userCertificateRepository,
                evaluationWeightRepository, jobApplicationRepository);
    }

    // save·saveAll·saveAndFlush·delete* 등 쓰기 메서드 호출이 한 건도 없어야 한다.
    private void assertNoWrites() {
        for (Object repository : allRepositories()) {
            List<String> writes = Mockito.mockingDetails(repository).getInvocations().stream()
                    .map(Invocation::getMethod)
                    .map(method -> method.getName())
                    .filter(name -> name.startsWith("save") || name.startsWith("delete") || name.startsWith("flush"))
                    .toList();
            assertThat(writes).as("쓰기 호출: %s", repository).isEmpty();
        }
    }

    private long[] tableCounts() {
        return new long[]{
                jobPostingRepository.count(),
                jobRequirementExtractionRepository.count(),
                evaluationReasoningCacheRepository.count(),
                userProfileRepository.count()
        };
    }
}
