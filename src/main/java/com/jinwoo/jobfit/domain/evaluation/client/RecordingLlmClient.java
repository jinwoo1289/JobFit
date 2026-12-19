package com.jinwoo.jobfit.domain.evaluation.client;

import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallErrorType;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallLog;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmResponseException;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmTimeoutException;
import com.jinwoo.jobfit.domain.evaluation.service.LlmCallLogRecorder;
import com.jinwoo.jobfit.domain.evaluation.vo.LlmCallTag;
import com.jinwoo.jobfit.global.filter.RequestIdFilter;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.function.LongSupplier;

/**
 * OpenAI 호출을 감싸 호출마다 기록 1행(토큰·소요 시간·성공/실패 분류)을 남긴다. 서비스는 LlmClient로 이 빈을 주입받는다.
 * 결과와 예외는 손대지 않고 그대로 돌려준다. 그래서 breaker 집계·fallback 등 기존 장애 처리 동작은 바뀌지 않는다.
 * 기록을 언제 저장할지(요청이 끝난 뒤 / 바로)는 LlmCallLogRecorder가 정한다. 기록 실패가 평가를 깨지 않도록 예외는 삼킨다.
 *
 * 한계: HTTP는 성공했지만 호출한 쪽에서 JSON 파싱에 실패한 호출은 SUCCESS로 남는다(래퍼는 파싱 결과를 모른다).
 */
@Slf4j
@Primary
@Component
public class RecordingLlmClient implements LlmClient {

    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final OpenAiLlmClient delegate;
    private final LlmCallLogRecorder recorder;
    private final Clock clock;
    // 소요 시간은 단조 시계(nanoTime)로 잰다. Clock은 기록 시각에만 쓴다(고정 clock 설정 시 소요 시간이 0이 되지 않도록).
    private final LongSupplier nanoTime;

    @Autowired
    public RecordingLlmClient(OpenAiLlmClient delegate, LlmCallLogRecorder recorder, Clock clock) {
        this(delegate, recorder, clock, System::nanoTime);
    }

    RecordingLlmClient(OpenAiLlmClient delegate, LlmCallLogRecorder recorder, Clock clock, LongSupplier nanoTime) {
        this.delegate = delegate;
        this.recorder = recorder;
        this.clock = clock;
        this.nanoTime = nanoTime;
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        return recordAndCall(systemPrompt, userPrompt, null, null);
    }

    @Override
    public String complete(String systemPrompt, String userPrompt, JsonSchemaFormat responseSchema) {
        return recordAndCall(systemPrompt, userPrompt, responseSchema, null);
    }

    @Override
    public String complete(String systemPrompt, String userPrompt, LlmCallTag tag) {
        return recordAndCall(systemPrompt, userPrompt, null, tag);
    }

    @Override
    public String complete(String systemPrompt, String userPrompt, JsonSchemaFormat responseSchema, LlmCallTag tag) {
        return recordAndCall(systemPrompt, userPrompt, responseSchema, tag);
    }

    private String recordAndCall(String systemPrompt, String userPrompt, JsonSchemaFormat responseSchema, LlmCallTag tag) {
        String requestId = MDC.get(RequestIdFilter.MDC_KEY);
        long startedAt = nanoTime.getAsLong();
        LlmCompletion completion;
        try {
            completion = delegate.completeWithUsage(systemPrompt, userPrompt, responseSchema);
        } catch (RuntimeException e) {
            long durationMs = elapsedMs(startedAt);
            record(LlmCallLog.failure(requestId, tag, OpenAiLlmClient.MODEL, classify(e), durationMs, LocalDateTime.now(clock)));
            throw e;
        }
        long durationMs = elapsedMs(startedAt);
        record(LlmCallLog.success(requestId, tag, OpenAiLlmClient.MODEL, completion.usage(), durationMs, LocalDateTime.now(clock)));
        return completion.content();
    }

    private long elapsedMs(long startedAt) {
        return (nanoTime.getAsLong() - startedAt) / NANOS_PER_MILLI;
    }

    private void record(LlmCallLog callLog) {
        try {
            recorder.record(callLog);
        } catch (RuntimeException e) {
            log.warn("LLM 호출 기록 저장 실패(평가는 계속): 예외={}", e.getClass().getSimpleName());
        }
    }

    // 타임아웃은 LlmResponseException의 하위 타입이라 먼저 본다.
    private static LlmCallErrorType classify(RuntimeException e) {
        if (e instanceof LlmTimeoutException) {
            return LlmCallErrorType.TIMEOUT;
        }
        if (e instanceof LlmResponseException) {
            return LlmCallErrorType.EMPTY_RESPONSE;
        }
        if (e instanceof RestClientResponseException responseException) {
            if (responseException.getStatusCode().is4xxClientError()) {
                return LlmCallErrorType.HTTP_4XX;
            }
            if (responseException.getStatusCode().is5xxServerError()) {
                return LlmCallErrorType.HTTP_5XX;
            }
            return LlmCallErrorType.OTHER;
        }
        if (e instanceof ResourceAccessException) {
            return LlmCallErrorType.IO_ERROR;
        }
        return LlmCallErrorType.OTHER;
    }
}
