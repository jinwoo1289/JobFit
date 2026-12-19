package com.jinwoo.jobfit.domain.evaluation.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.jinwoo.jobfit.domain.evaluation.client.LlmUsage;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallLog;
import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallType;
import com.jinwoo.jobfit.domain.evaluation.vo.LlmCallTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

/**
 * 기록을 언제 저장하는지 확인한다. HTTP 요청 안(버퍼 모드)에서는 평가 중에 저장하지 않고 요청이 끝날 때 한 번에 저장하고,
 * 요청 밖(eval 러너 등)에서는 바로 저장한다. 저장 실패는 호출한 쪽으로 퍼지지 않는다.
 */
class LlmCallLogRecorderTest {

    private LlmCallLogWriter writer;
    private LlmCallLogRecorder recorder;
    private Logger recorderLogger;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        writer = mock(LlmCallLogWriter.class);
        recorder = new LlmCallLogRecorder(writer);
        recorderLogger = (Logger) LoggerFactory.getLogger(LlmCallLogRecorder.class);
        logs = new ListAppender<>();
        logs.start();
        recorderLogger.addAppender(logs);
    }

    @AfterEach
    void clearBuffer() {
        // 버퍼는 스레드에 묶이므로 테스트 사이에 남지 않게 비운다.
        recorder.flush();
        recorderLogger.detachAppender(logs);
    }

    // PR 2에서 응답 시간 중 기록 저장(flush)이 차지하는 몫을 집계하려고, 요청마다 INFO 한 줄을 고정 형식으로 남긴다.
    @Test
    void flush_logsCountAndDurationAtInfo_inAggregatableFormat() {
        recorder.startBuffering();
        recorder.record(log(LlmCallType.EXTRACTION));
        recorder.record(log(LlmCallType.REASONING));

        recorder.flush();

        assertThat(flushLogs()).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.INFO);
            assertThat(event.getFormattedMessage())
                    .matches("\\[llm-log-flush\\] requestId=req-1 count=2 flushMicros=\\d+ saved=true");
        });
    }

    @Test
    void flushFailure_isAlsoLoggedWithSavedFalse() {
        doThrow(new IllegalStateException("DB 연결 실패")).when(writer).writeAll(any());
        recorder.startBuffering();
        recorder.record(log(LlmCallType.EXTRACTION));

        recorder.flush();

        assertThat(flushLogs()).singleElement()
                .satisfies(event -> assertThat(event.getFormattedMessage())
                        .matches("\\[llm-log-flush\\] requestId=req-1 count=1 flushMicros=\\d+ saved=false"));
    }

    @Test
    void flush_withoutRecords_logsNothing() {
        recorder.startBuffering();

        recorder.flush();

        assertThat(flushLogs()).isEmpty();
    }

    private List<ILoggingEvent> flushLogs() {
        return logs.list.stream().filter(event -> event.getFormattedMessage().startsWith("[llm-log-flush]")).toList();
    }

    @Test
    void outsideRequest_writesImmediately() {
        LlmCallLog log = log(LlmCallType.EXTRACTION);

        recorder.record(log);

        verify(writer).writeAll(List.of(log));
    }

    @Test
    void buffering_writesNothingUntilFlush_thenWritesAllInOneCall() {
        LlmCallLog extraction = log(LlmCallType.EXTRACTION);
        LlmCallLog reasoning = log(LlmCallType.REASONING);

        recorder.startBuffering();
        recorder.record(extraction);
        recorder.record(reasoning);

        verify(writer, never()).writeAll(any());

        recorder.flush();

        verify(writer).writeAll(List.of(extraction, reasoning));
    }

    @Test
    void flush_endsBuffering_soLaterRecordsAreWrittenImmediately() {
        recorder.startBuffering();
        recorder.flush();
        reset(writer);

        LlmCallLog log = log(LlmCallType.EXTRACTION);
        recorder.record(log);

        verify(writer).writeAll(List.of(log));
    }

    @Test
    void flush_withoutRecords_writesNothing() {
        recorder.startBuffering();

        recorder.flush();
        recorder.flush();

        verify(writer, never()).writeAll(any());
    }

    @Test
    void writeFailure_isSwallowed_inBothModes() {
        doThrow(new IllegalStateException("DB 연결 실패")).when(writer).writeAll(any());

        assertThatCode(() -> recorder.record(log(LlmCallType.EXTRACTION))).doesNotThrowAnyException();

        recorder.startBuffering();
        recorder.record(log(LlmCallType.EXTRACTION));
        assertThatCode(() -> recorder.flush()).doesNotThrowAnyException();
    }

    @Test
    void flushFailure_stillClearsBuffer() {
        doThrow(new IllegalStateException("DB 연결 실패")).when(writer).writeAll(any());
        recorder.startBuffering();
        recorder.record(log(LlmCallType.EXTRACTION));
        recorder.flush();
        reset(writer);

        recorder.flush();

        verify(writer, never()).writeAll(any());
    }

    private static LlmCallLog log(LlmCallType callType) {
        return LlmCallLog.success("req-1", new LlmCallTag(callType, 1, 42L), "gpt-4o",
                new LlmUsage(10, 5, 0), 100L, LocalDateTime.of(2026, 12, 19, 17, 0));
    }
}
