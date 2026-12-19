package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.client.JsonSchemaFormat;
import com.jinwoo.jobfit.domain.evaluation.client.LlmCompletion;
import com.jinwoo.jobfit.domain.evaluation.client.LlmUsage;
import com.jinwoo.jobfit.domain.evaluation.client.OpenAiLlmClient;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallLog;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallStatus;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallType;
import com.jinwoo.jobfit.domain.evaluation.repository.LlmCallLogRepository;
import com.jinwoo.jobfit.domain.job.dto.JobPostingCreateRequest;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import com.jinwoo.jobfit.domain.job.repository.JobPostingRepository;
import com.jinwoo.jobfit.domain.job.service.JobPostingService;
import com.jinwoo.jobfit.domain.user.dto.EvaluationWeightRequest;
import com.jinwoo.jobfit.domain.user.dto.UserProfileCreateRequest;
import com.jinwoo.jobfit.domain.user.dto.UserProjectRequest;
import com.jinwoo.jobfit.domain.user.dto.UserSkillRequest;
import com.jinwoo.jobfit.domain.user.entity.CareerLevel;
import com.jinwoo.jobfit.domain.user.entity.EmploymentType;
import com.jinwoo.jobfit.domain.user.service.UserProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * HTTP 진입점별로 LLM 호출 기록이 빠짐없이, 요청 단위로 묶여 남는지 실제 스프링 컨텍스트로 확인한다.
 * 기록 래퍼는 그대로 두고 그 안쪽의 OpenAiLlmClient만 목으로 바꾼다(LlmClient를 목으로 바꾸면 래퍼까지 대체된다).
 * 기록·캐시 저장이 REQUIRES_NEW라 테스트 트랜잭션 롤백으로 정리되지 않으므로, 이 테스트가 만든 행을 @AfterEach에서 직접 지운다.
 * 시드 공고의 캐시를 건드리지 않도록 evaluateAll은 호출하지 않는다.
 */
@SpringBootTest(properties = "jobfit.profile.edit-enabled=true")
@AutoConfigureMockMvc
class LlmCallLogPathTest {

    private static final String EXTRACTION_JSON = """
            {"requiredSkills": ["Java"], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
            """;
    private static final String REASONING_JSON = """
            {"matchedPoints": [], "gapPoints": [], "checkPoints": ["테스트 확인 항목"]}
            """;

    @MockitoBean
    private OpenAiLlmClient openAiLlmClient;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private LlmCallLogRepository llmCallLogRepository;
    @Autowired
    private UserProfileService userProfileService;
    @Autowired
    private JobPostingService jobPostingService;
    @Autowired
    private JobPostingRepository jobPostingRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private long maxIdBefore;
    private Long profileId;
    private Long jobPostingId;

    @BeforeEach
    void setUp() {
        when(openAiLlmClient.completeWithUsage(anyString(), anyString(), any(JsonSchemaFormat.class)))
                .thenReturn(new LlmCompletion(EXTRACTION_JSON, new LlmUsage(1000, 200, 0)));
        when(openAiLlmClient.completeWithUsage(anyString(), anyString(), isNull()))
                .thenReturn(new LlmCompletion(REASONING_JSON, new LlmUsage(800, 100, 0)));

        Long maxId = jdbcTemplate.queryForObject("SELECT coalesce(max(id), 0) FROM llm_call_logs", Long.class);
        maxIdBefore = maxId == null ? 0 : maxId;
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM llm_call_logs WHERE id > ?", maxIdBefore);
        if (jobPostingId != null) {
            jdbcTemplate.update("DELETE FROM evaluation_reasoning_caches WHERE job_posting_id = ?", jobPostingId);
            jdbcTemplate.update("DELETE FROM job_requirement_extractions WHERE job_posting_id = ?", jobPostingId);
            jdbcTemplate.update("DELETE FROM job_postings WHERE id = ?", jobPostingId);
        }
        if (profileId != null) {
            userProfileService.delete(profileId);
        }
    }

    @Test
    void instantEvaluation_recordsOneExtractionCall_withoutJobPostingId() throws Exception {
        performInstantEvaluation();

        List<LlmCallLog> logs = newLogs();
        assertThat(logs).hasSize(1);
        LlmCallLog log = logs.get(0);
        assertThat(log.getCallType()).isEqualTo(LlmCallType.EXTRACTION);
        assertThat(log.getPromptVersion()).isEqualTo(JobRequirementExtractor.EXTRACTION_PROMPT_VERSION);
        assertThat(log.getJobPostingId()).isNull();
        assertThat(log.getRequestId()).isNotBlank();
        assertThat(log.getStatus()).isEqualTo(LlmCallStatus.SUCCESS);
        assertThat(log.getPromptTokens()).isEqualTo(1000);
    }

    @Test
    void separateRequests_getDifferentRequestIds() throws Exception {
        performInstantEvaluation();
        performInstantEvaluation();

        List<LlmCallLog> logs = newLogs();
        assertThat(logs).hasSize(2);
        assertThat(logs.get(0).getRequestId()).isNotEqualTo(logs.get(1).getRequestId());
    }

    @Test
    void evaluateOne_recordsExtractionAndReasoning_underOneRequestId_andCacheHitRecordsNothing() throws Exception {
        createProfileAndPosting();

        mockMvc.perform(get("/api/evaluations/{userProfileId}/jobs/{jobPostingId}", profileId, jobPostingId))
                .andExpect(status().isOk());

        List<LlmCallLog> logs = newLogs();
        assertThat(logs).extracting(LlmCallLog::getCallType)
                .containsExactly(LlmCallType.EXTRACTION, LlmCallType.REASONING);
        assertThat(logs).extracting(LlmCallLog::getJobPostingId).containsOnly(jobPostingId);
        assertThat(logs).extracting(LlmCallLog::getPromptVersion)
                .containsExactly(JobRequirementExtractor.EXTRACTION_PROMPT_VERSION,
                        EvaluationReasoningGenerator.REASONING_PROMPT_VERSION);
        assertThat(logs.get(0).getRequestId()).isNotBlank().isEqualTo(logs.get(1).getRequestId());

        // 두 번째 평가는 추출·근거 모두 캐시를 읽으므로 LLM 호출도 기록도 없다.
        mockMvc.perform(get("/api/evaluations/{userProfileId}/jobs/{jobPostingId}", profileId, jobPostingId))
                .andExpect(status().isOk());
        assertThat(newLogs()).hasSize(2);
    }

    private List<LlmCallLog> newLogs() {
        return llmCallLogRepository.findByIdGreaterThanOrderByIdAsc(maxIdBefore);
    }

    private void performInstantEvaluation() throws Exception {
        // 즉석 평가는 IP별 하루 호출 상한이 있어 요청마다 다른 IP를 쓴다.
        String clientIp = "203.0.113." + ThreadLocalRandom.current().nextInt(1, 255);
        mockMvc.perform(post("/api/instant-evaluations")
                        .header("X-Forwarded-For", clientIp)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "originalUrl": "https://example.com/jobs/1",
                                  "companyName": "테스트 회사",
                                  "title": "백엔드 개발자",
                                  "experienceLevel": "신입",
                                  "description": "Java 서버 개발",
                                  "profile": {
                                    "desiredJob": "백엔드 개발자",
                                    "careerLevel": "NEW_GRADUATE",
                                    "yearsOfExperience": 0,
                                    "desiredLocation": null,
                                    "employmentTypes": [],
                                    "skills": ["Java"],
                                    "projects": [],
                                    "certificates": []
                                  },
                                  "weights": {"skillWeight": 40, "experienceWeight": 30, "preferenceWeight": 20, "certificateWeight": 10}
                                }
                                """))
                .andExpect(status().isOk());
    }

    private void createProfileAndPosting() {
        profileId = userProfileService.create(new UserProfileCreateRequest(
                "백엔드 개발자",
                CareerLevel.NEW_GRADUATE,
                null,
                "서울",
                Set.of(EmploymentType.FULL_TIME),
                List.of(new UserSkillRequest("Java")),
                List.of(new UserProjectRequest("JobFit", "채용 적합도 서비스", List.of("Java"))),
                List.of(),
                new EvaluationWeightRequest(40, 30, 20, 10)
        )).id();

        String externalId = "test-llm-log-" + UUID.randomUUID();
        jobPostingService.create(new JobPostingCreateRequest(
                JobSource.SARAMIN,
                externalId,
                "테스트회사",
                "LLM 기록 테스트 공고",
                "https://example.com/" + externalId,
                "서울",
                "신입",
                "학력무관",
                "Java",
                "Java 백엔드 개발자를 모집합니다.",
                CloseType.ALWAYS_OPEN,
                null
        ));
        jobPostingId = jobPostingRepository.findBySourceAndExternalId(JobSource.SARAMIN, externalId).orElseThrow().getId();
    }
}
