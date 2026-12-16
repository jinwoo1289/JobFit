package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.client.OpenAiLlmClient;
import com.jinwoo.jobfit.domain.evaluation.client.OpenAiStubServer;
import com.jinwoo.jobfit.domain.evaluation.entity.JobRequirementExtractionEntity;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmTimeoutException;
import com.jinwoo.jobfit.domain.evaluation.repository.JobRequirementExtractionRepository;
import com.jinwoo.jobfit.domain.evaluation.vo.JobCategory;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 실제 OpenAiLlmClient가 read 타임아웃으로 실패할 때, 추출기의 기존 장애 처리 흐름(breaker 집계, 옛 캐시 유지,
 * 정규식 fallback)이 그대로 동작하는지 검증한다. 응답 지연은 로컬 스텁 서버로 재현하며 실제 OpenAI는 호출하지 않는다.
 */
class JobRequirementExtractorTimeoutTest {

    private static final Duration READ_TIMEOUT = Duration.ofMillis(200);
    private static final Duration SLOW_RESPONSE_DELAY = Duration.ofSeconds(2);

    private OpenAiStubServer stub;
    private OpenAiLlmClient timingOutClient;

    // 유효한 추출 결과를 늦게 돌려준다. 타임아웃이 없으면 이 응답이 성공으로 처리되므로, 실패 경로는 오직 타임아웃으로만 타게 된다.
    private static final String VALID_EXTRACTION_RESPONSE = """
            {"requiredSkills": ["Kotlin"], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
            """;

    @BeforeEach
    void startSlowStub() {
        stub = OpenAiStubServer.respondingAfter(SLOW_RESPONSE_DELAY, VALID_EXTRACTION_RESPONSE);
        timingOutClient = new OpenAiLlmClient("test-key", stub.baseUrl(), Duration.ofSeconds(1), READ_TIMEOUT);
    }

    @AfterEach
    void stopStub() {
        stub.close();
    }

    @Test
    void extract_consecutiveTimeouts_countAsBreakerFailuresAndSkipLlmForRemainingPostings() {
        JobRequirementExtractor extractor = extractorWith(neverCachedRepository());
        LlmCallBreaker breaker = new LlmCallBreaker();

        for (int i = 0; i < 5; i++) {
            extractor.extract(jobPosting(), breaker);
        }

        assertThat(breaker.isOpen()).isTrue();
        assertThat(stub.requestCount()).isEqualTo(LlmCallBreaker.CONSECUTIVE_FAILURE_THRESHOLD);
    }

    @Test
    void extract_timeoutWithOldVersionCache_usesOldCacheWithoutOverwriting() {
        JobPosting jobPosting = jobPosting();
        int oldVersion = JobRequirementExtractor.EXTRACTION_PROMPT_VERSION - 1;
        JobRequirementExtractionEntity staleEntity = new JobRequirementExtractionEntity(jobPosting,
                new JobRequirementExtraction(List.of("Java"), List.of(), null, null, true, List.of(), List.of(),
                        JobCategory.BACKEND_DEVELOPMENT),
                oldVersion);
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(staleEntity));

        JobRequirementExtraction extraction = extractorWith(repository).extract(jobPosting);

        assertThat(stub.requestCount()).isEqualTo(1);
        assertThat(extraction.requiredSkills()).containsExactly("Java");
        assertThat(extraction.jobCategory()).isEqualTo(JobCategory.BACKEND_DEVELOPMENT);
        Mockito.verify(repository, Mockito.never()).save(Mockito.any());
        assertThat(staleEntity.isExtractedWith(oldVersion)).isTrue();
    }

    @Test
    void extract_timeoutWithoutCache_returnsRegexFallbackWithoutSaving() {
        JobRequirementExtractionRepository repository = neverCachedRepository();

        JobRequirementExtraction extraction = extractorWith(repository).extract(jobPosting());

        assertThat(stub.requestCount()).isEqualTo(1);
        assertThat(extraction.requiredSkills()).isEmpty();
        assertThat(extraction.jobCategory()).isNull();
        Mockito.verify(repository, Mockito.never()).save(Mockito.any());
    }

    // 재추출 경로는 LLM 실패를 LlmResponseException으로 알린다. 타임아웃은 이미 그 계열이므로 다시 감싸지 않고 타입을 유지한다.
    @Test
    void reExtract_timeout_propagatesLlmTimeoutExceptionWithoutRewrapping() {
        JobRequirementExtractionRepository repository = neverCachedRepository();

        assertThatThrownBy(() -> extractorWith(repository).reExtract(jobPosting()))
                .isExactlyInstanceOf(LlmTimeoutException.class);
        Mockito.verify(repository, Mockito.never()).save(Mockito.any());
    }

    private JobRequirementExtractor extractorWith(JobRequirementExtractionRepository repository) {
        return new JobRequirementExtractor(timingOutClient, new JobRequirementParser(), new ObjectMapper(), repository);
    }

    private JobRequirementExtractionRepository neverCachedRepository() {
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.empty());
        return repository;
    }

    // 합성 공고. 이 테스트는 LLM 실패 경로만 보므로 본문 내용은 결과에 영향이 없다.
    private JobPosting jobPosting() {
        return new JobPosting(
                JobSource.SARAMIN,
                "timeout-test-1",
                "테스트회사",
                "백엔드 개발자 신입",
                "https://example.com/jobs/timeout-test-1",
                "서울",
                "신입",
                "학력무관",
                "Java,Spring",
                "백엔드 서버 개발",
                CloseType.FIXED_DATE,
                LocalDateTime.parse("2026-12-31T23:59:59")
        );
    }
}
