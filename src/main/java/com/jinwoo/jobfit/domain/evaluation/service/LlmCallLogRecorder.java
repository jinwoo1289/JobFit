package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * LLM 호출 기록을 언제 저장할지 정한다.
 * HTTP 요청 안에서는 평가 도중에 저장하지 않고 스레드별 버퍼에 모았다가, 요청이 끝나 평가 트랜잭션이 커넥션을 모두 놓은 뒤
 * (LlmCallLogFlushFilter) 한 번에 저장한다. 평가 도중 저장하면 평가가 쥔 커넥션(readOnly 조회 + REQUIRES_NEW 추출·근거) 위에
 * 하나를 더 잡아, 동시 요청 시 풀이 고갈되는 기준이 낮아진다(평가 1건당 2개 → 3개).
 * 요청 밖(eval 러너 등 버퍼를 시작하지 않은 스레드)에서는 바로 저장한다.
 * 저장 실패는 경고 로그만 남기고 호출한 쪽으로 퍼뜨리지 않는다(기록 때문에 평가가 실패하면 안 된다).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LlmCallLogRecorder {

    // 버퍼가 없으면(null) 요청 밖이라 바로 저장한다.
    private static final ThreadLocal<List<LlmCallLog>> BUFFER = new ThreadLocal<>();

    private final LlmCallLogWriter writer;

    public void startBuffering() {
        if (BUFFER.get() == null) {
            BUFFER.set(new ArrayList<>());
        }
    }

    public void record(LlmCallLog callLog) {
        List<LlmCallLog> buffer = BUFFER.get();
        if (buffer != null) {
            buffer.add(callLog);
            return;
        }
        write(List.of(callLog));
    }

    // 버퍼를 비우고 버퍼 모드를 끝낸다. 저장이 실패해도 버퍼는 비운다(스레드 재사용 시 다음 요청에 섞이지 않도록).
    public void flush() {
        List<LlmCallLog> buffer = BUFFER.get();
        BUFFER.remove();
        if (buffer == null || buffer.isEmpty()) {
            return;
        }
        write(buffer);
    }

    private void write(List<LlmCallLog> logs) {
        try {
            writer.writeAll(logs);
        } catch (RuntimeException e) {
            log.warn("LLM 호출 기록 저장 실패(평가는 계속): 건수={}, 예외={}", logs.size(), e.getClass().getSimpleName());
        }
    }
}
