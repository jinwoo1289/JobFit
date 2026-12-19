package com.jinwoo.jobfit.domain.evaluation.client;

import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallErrorType;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallLog;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallStatus;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallType;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmResponseException;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmTimeoutException;
import com.jinwoo.jobfit.domain.evaluation.service.LlmCallLogRecorder;
import com.jinwoo.jobfit.domain.evaluation.vo.LlmCallTag;
import com.jinwoo.jobfit.global.filter.RequestIdFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 래퍼가 LLM 호출마다 기록 1행을 남기고, 결과·예외는 손대지 않고 그대로 넘기는지 확인한다.
 * 실제 OpenAI·DB는 쓰지 않는다(위임 대상과 기록기 모두 목). 언제 저장하는지(버퍼·즉시)는 LlmCallLogRecorderTest에서 본다.
 */
class RecordingLlmClientTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-19T08:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 19, 17, 0);
    private static final LlmCallTag EXTRACTION_TAG = new LlmCallTag(LlmCallType.EXTRACTION, 6, 42L);
    private static final JsonSchemaFormat SCHEMA = new JsonSchemaFormat("extraction", Map.of("type", "object"));

    private OpenAiLlmClient delegate;
    private LlmCallLogRecorder recorder;
    private RecordingLlmClient client;

    @BeforeEach
    void setUp() {
        delegate = mock(OpenAiLlmClient.class);
        recorder = mock(LlmCallLogRecorder.class);
        // 호출 전후로 nanoTime이 1.5초(1_500_000_000ns) 흐른 것처럼 만든다.
        AtomicLong ticks = new AtomicLong();
        client = new RecordingLlmClient(delegate, recorder, CLOCK, () -> ticks.getAndAdd(1_500_000_000L));
        MDC.put(RequestIdFilter.MDC_KEY, "req-1");
    }

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void success_recordsOneRowWithTagUsageModelRequestIdAndDuration() {
        when(delegate.completeWithUsage("system", "user", SCHEMA))
                .thenReturn(new LlmCompletion("응답", new LlmUsage(1200, 340, 0)));

        String content = client.complete("system", "user", SCHEMA, EXTRACTION_TAG);

        assertThat(content).isEqualTo("응답");
        LlmCallLog log = recorded();
        assertThat(log.getRequestId()).isEqualTo("req-1");
        assertThat(log.getCallType()).isEqualTo(LlmCallType.EXTRACTION);
        assertThat(log.getPromptVersion()).isEqualTo(6);
        assertThat(log.getJobPostingId()).isEqualTo(42L);
        assertThat(log.getModel()).isEqualTo(OpenAiLlmClient.MODEL);
        assertThat(log.getStatus()).isEqualTo(LlmCallStatus.SUCCESS);
        assertThat(log.getErrorType()).isNull();
        assertThat(log.getPromptTokens()).isEqualTo(1200);
        assertThat(log.getCompletionTokens()).isEqualTo(340);
        assertThat(log.getCachedTokens()).isZero();
        assertThat(log.getDurationMs()).isEqualTo(1500L);
        assertThat(log.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void successWithoutSchema_passesNullSchemaToDelegate() {
        when(delegate.completeWithUsage(anyString(), anyString(), isNull()))
                .thenReturn(new LlmCompletion("근거", new LlmUsage(10, 5, null)));

        String content = client.complete("system", "user", new LlmCallTag(LlmCallType.REASONING, 1, 42L));

        assertThat(content).isEqualTo("근거");
        assertThat(recorded().getCallType()).isEqualTo(LlmCallType.REASONING);
    }

    @Test
    void timeout_recordsTimeoutWithoutTokens_andRethrowsSameException() {
        LlmTimeoutException timeout = new LlmTimeoutException("OpenAI 호출 시간을 초과했습니다", null);
        when(delegate.completeWithUsage(anyString(), anyString(), any())).thenThrow(timeout);

        assertThatThrownBy(() -> client.complete("system", "user", SCHEMA, EXTRACTION_TAG)).isSameAs(timeout);

        LlmCallLog log = recorded();
        assertThat(log.getStatus()).isEqualTo(LlmCallStatus.FAILURE);
        assertThat(log.getErrorType()).isEqualTo(LlmCallErrorType.TIMEOUT);
        assertThat(log.getPromptTokens()).isNull();
        assertThat(log.getCompletionTokens()).isNull();
        assertThat(log.getCachedTokens()).isNull();
        assertThat(log.getDurationMs()).isEqualTo(1500L);
    }

    @Test
    void failures_areClassifiedWithoutStoringMessages() {
        assertErrorType(new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS), LlmCallErrorType.HTTP_4XX);
        assertErrorType(new HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR), LlmCallErrorType.HTTP_5XX);
        assertErrorType(new LlmResponseException("OpenAI 응답 content가 비어 있습니다."), LlmCallErrorType.EMPTY_RESPONSE);
        assertErrorType(new ResourceAccessException("Connection refused"), LlmCallErrorType.IO_ERROR);
        assertErrorType(new IllegalStateException("예상 못 한 오류"), LlmCallErrorType.OTHER);
    }

    @Test
    void recorderFailure_onSuccess_stillReturnsContent() {
        when(delegate.completeWithUsage(anyString(), anyString(), any()))
                .thenReturn(new LlmCompletion("응답", new LlmUsage(1, 1, 0)));
        doThrow(new IllegalStateException("DB 연결 실패")).when(recorder).record(any());

        assertThat(client.complete("system", "user", SCHEMA, EXTRACTION_TAG)).isEqualTo("응답");
    }

    @Test
    void recorderFailure_onLlmFailure_rethrowsOriginalLlmException() {
        LlmTimeoutException timeout = new LlmTimeoutException("OpenAI 호출 시간을 초과했습니다", null);
        when(delegate.completeWithUsage(anyString(), anyString(), any())).thenThrow(timeout);
        doThrow(new IllegalStateException("DB 연결 실패")).when(recorder).record(any());

        assertThatThrownBy(() -> client.complete("system", "user", SCHEMA, EXTRACTION_TAG)).isSameAs(timeout);
    }

    @Test
    void withoutRequestId_recordsNullRequestId() {
        MDC.clear();
        when(delegate.completeWithUsage(anyString(), anyString(), any()))
                .thenReturn(new LlmCompletion("응답", new LlmUsage(1, 1, 0)));

        client.complete("system", "user", SCHEMA, EXTRACTION_TAG);

        assertThat(recorded().getRequestId()).isNull();
    }

    @Test
    void untaggedCall_isStillRecorded_withoutTagValues() {
        when(delegate.completeWithUsage(anyString(), anyString(), any()))
                .thenReturn(new LlmCompletion("응답", new LlmUsage(1, 1, 0)));

        client.complete("system", "user", SCHEMA);

        LlmCallLog log = recorded();
        assertThat(log.getCallType()).isNull();
        assertThat(log.getPromptVersion()).isNull();
        assertThat(log.getJobPostingId()).isNull();
        assertThat(log.getStatus()).isEqualTo(LlmCallStatus.SUCCESS);
    }

    private void assertErrorType(RuntimeException thrown, LlmCallErrorType expected) {
        org.mockito.Mockito.reset(delegate, recorder);
        when(delegate.completeWithUsage(anyString(), anyString(), any())).thenThrow(thrown);

        assertThatThrownBy(() -> client.complete("system", "user", SCHEMA, EXTRACTION_TAG)).isSameAs(thrown);

        LlmCallLog log = recorded();
        assertThat(log.getStatus()).isEqualTo(LlmCallStatus.FAILURE);
        assertThat(log.getErrorType()).as("%s", thrown.getClass().getSimpleName()).isEqualTo(expected);
    }

    private LlmCallLog recorded() {
        ArgumentCaptor<LlmCallLog> captor = ArgumentCaptor.forClass(LlmCallLog.class);
        verify(recorder, times(1)).record(captor.capture());
        return captor.getValue();
    }
}
