package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.client.JsonSchemaFormat;
import com.jinwoo.jobfit.domain.evaluation.client.LlmCompletion;
import com.jinwoo.jobfit.domain.evaluation.client.LlmUsage;
import com.jinwoo.jobfit.domain.evaluation.client.OpenAiLlmClient;
import com.jinwoo.jobfit.domain.job.dto.JobPostingCreateRequest;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import com.jinwoo.jobfit.domain.job.repository.JobPostingRepository;
import com.jinwoo.jobfit.domain.job.service.JobPostingService;
import com.jinwoo.jobfit.domain.user.dto.EvaluationWeightRequest;
import com.jinwoo.jobfit.domain.user.dto.UserProfileCreateRequest;
import com.jinwoo.jobfit.domain.user.dto.UserSkillRequest;
import com.jinwoo.jobfit.domain.user.entity.CareerLevel;
import com.jinwoo.jobfit.domain.user.entity.EmploymentType;
import com.jinwoo.jobfit.domain.user.service.UserProfileService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

/**
 * 프롬프트·모델을 바꿔 배포한 뒤의 첫 전체 평가가 중간에 끊겨도, 다시 실행하면 이미 저장된 공고는 건너뛰고
 * 나머지만 LLM을 부르는지 실제 DB로 확인한다. 추출·근거 저장이 공고마다 따로 커밋(REQUIRES_NEW)되는 데 기대는 동작이다.
 *
 * 끊김은 LLM 호출 중 Error로 흉내 낸다. RuntimeException은 fallback으로 처리돼 평가가 계속되므로 쓰지 않는다.
 * evaluateAll이 로컬 DB의 실제 공고 캐시를 덮어쓰지 않도록 findAll은 이 테스트가 만든 공고만 돌려준다.
 */
@SpringBootTest(properties = "jobfit.profile.edit-enabled=true")
class EvaluateAllResumeTest {

    private static final String EXTRACTION_JSON = """
            {"requiredSkills": ["Java"], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
            """;
    private static final String REASONING_JSON = """
            {"matchedPoints": [], "gapPoints": [], "checkPoints": ["테스트 확인 항목"]}
            """;

    @MockitoBean
    private OpenAiLlmClient openAiLlmClient;
    @MockitoSpyBean
    private JobPostingRepository jobPostingRepository;
    @Autowired
    private EvaluationQueryService evaluationQueryService;
    @Autowired
    private UserProfileService userProfileService;
    @Autowired
    private JobPostingService jobPostingService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final String runId = UUID.randomUUID().toString();
    private final List<JobPosting> postings = new ArrayList<>();
    // "추출 1", "근거 2"처럼 어떤 공고에 어떤 호출을 했는지 순서대로 남긴다.
    private final List<String> calls = new ArrayList<>();
    private String interruptAt;
    private long maxLogIdBefore;
    private Long profileId;

    @BeforeEach
    void setUp() {
        Long maxId = jdbcTemplate.queryForObject("SELECT coalesce(max(id), 0) FROM llm_call_logs", Long.class);
        maxLogIdBefore = maxId == null ? 0 : maxId;
        when(openAiLlmClient.completeWithUsage(anyString(), anyString(), any(JsonSchemaFormat.class)))
                .thenAnswer(invocation -> respond("추출", invocation.getArgument(1), EXTRACTION_JSON));
        when(openAiLlmClient.completeWithUsage(anyString(), anyString(), isNull()))
                .thenAnswer(invocation -> respond("근거", invocation.getArgument(1), REASONING_JSON));

        profileId = userProfileService.create(new UserProfileCreateRequest(
                "백엔드 개발자", CareerLevel.NEW_GRADUATE, null, "서울", Set.of(EmploymentType.FULL_TIME),
                List.of(new UserSkillRequest("Java")), List.of(), List.of(),
                new EvaluationWeightRequest(40, 30, 20, 10))).id();
        for (int i = 1; i <= 3; i++) {
            postings.add(createPosting(i));
        }
        doReturn(postings).when(jobPostingRepository).findAll();
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM llm_call_logs WHERE id > ?", maxLogIdBefore);
        for (JobPosting posting : postings) {
            jdbcTemplate.update("DELETE FROM evaluation_reasoning_caches WHERE job_posting_id = ?", posting.getId());
            jdbcTemplate.update("DELETE FROM job_requirement_extractions WHERE job_posting_id = ?", posting.getId());
            jdbcTemplate.update("DELETE FROM job_postings WHERE id = ?", posting.getId());
        }
        if (profileId != null) {
            userProfileService.delete(profileId);
        }
    }

    @Test
    void evaluateAll_interruptedAfterVersionBump_resumesWithRemainingCallsOnly() {
        evaluationQueryService.evaluateAll(profileId);
        makeCachesOneVersionOld();
        calls.clear();

        interruptAt = "근거 2";
        assertThatThrownBy(() -> evaluationQueryService.evaluateAll(profileId)).isInstanceOf(Interrupted.class);
        assertThat(calls).containsExactly("추출 1", "근거 1", "추출 2", "근거 2");

        interruptAt = null;
        calls.clear();
        assertThat(evaluationQueryService.evaluateAll(profileId)).hasSize(3);
        // 공고 1은 모두 저장돼 있고, 공고 2는 추출까지만 저장돼 있다.
        assertThat(calls).containsExactly("근거 2", "추출 3", "근거 3");
    }

    // 배포를 되돌릴 때 옛 버전 캐시를 복원하면 LLM을 부르지 않는 근거이기도 하다(캐시 버전이 코드의 버전과 같으면 호출 0회).
    @Test
    void evaluateAll_allCachesInCurrentVersion_neverCallsLlm() {
        evaluationQueryService.evaluateAll(profileId);
        calls.clear();

        assertThat(evaluationQueryService.evaluateAll(profileId)).hasSize(3);

        assertThat(calls).isEmpty();
    }

    private LlmCompletion respond(String type, String userPrompt, String json) {
        int number = 1;
        while (!userPrompt.contains(title(number))) {
            number++;
            if (number > 3) {
                throw new IllegalStateException("이 테스트의 공고가 아닌 호출");
            }
        }
        String call = type + " " + number;
        calls.add(call);
        if (call.equals(interruptAt)) {
            throw new Interrupted();
        }
        return new LlmCompletion(json, new LlmUsage(1, 1, 0));
    }

    private void makeCachesOneVersionOld() {
        for (JobPosting posting : postings) {
            assertThat(jdbcTemplate.update("UPDATE job_requirement_extractions SET prompt_version = prompt_version - 1 WHERE job_posting_id = ?",
                    posting.getId())).isEqualTo(1);
            assertThat(jdbcTemplate.update("UPDATE evaluation_reasoning_caches SET reasoning_prompt_version = reasoning_prompt_version - 1 WHERE job_posting_id = ?",
                    posting.getId())).isEqualTo(1);
        }
    }

    private JobPosting createPosting(int number) {
        String externalId = "test-resume-" + number + "-" + runId;
        jobPostingService.create(new JobPostingCreateRequest(
                JobSource.OTHER, externalId, "테스트회사", title(number), "https://example.com/" + externalId,
                "서울", "신입", "학력무관", "Java", "Java 백엔드 개발자를 모집합니다.", CloseType.ALWAYS_OPEN, null));
        return jobPostingRepository.findBySourceAndExternalId(JobSource.OTHER, externalId).orElseThrow();
    }

    private String title(int number) {
        return "재실행 테스트 공고 " + number + " " + runId;
    }

    private static class Interrupted extends Error {
    }
}
