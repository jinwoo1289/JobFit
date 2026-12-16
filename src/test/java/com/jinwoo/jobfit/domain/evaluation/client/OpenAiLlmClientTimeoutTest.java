package com.jinwoo.jobfit.domain.evaluation.client;

import com.jinwoo.jobfit.domain.evaluation.exception.LlmResponseException;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 로컬 스텁 서버로 OpenAI 응답 지연을 재현해 read 타임아웃을 검증한다. 실제 OpenAI는 호출하지 않는다.
 */
class OpenAiLlmClientTimeoutTest {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    private static final Duration READ_TIMEOUT = Duration.ofMillis(200);
    // 타임아웃보다 충분히 길게 잡아, 타이밍 차이로 테스트가 흔들리지 않게 한다.
    private static final Duration SLOW_RESPONSE_DELAY = Duration.ofSeconds(2);

    private OpenAiStubServer stub;

    @AfterEach
    void stopStub() {
        if (stub != null) {
            stub.close();
        }
    }

    @Test
    void complete_responseSlowerThanReadTimeout_throwsLlmTimeoutExceptionWithoutWaitingForResponse() {
        stub = OpenAiStubServer.respondingAfter(SLOW_RESPONSE_DELAY, "늦은 응답");
        OpenAiLlmClient client = new OpenAiLlmClient("test-key", stub.baseUrl(), CONNECT_TIMEOUT, READ_TIMEOUT);

        long startedAt = System.nanoTime();
        assertThatThrownBy(() -> client.complete("system", "user"))
                .isInstanceOf(LlmTimeoutException.class)
                .isInstanceOf(LlmResponseException.class);
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

        assertThat(elapsed).isLessThan(SLOW_RESPONSE_DELAY);
        assertThat(stub.requestCount()).isEqualTo(1);
    }

    @Test
    void complete_responseWithinReadTimeout_returnsContent() {
        stub = OpenAiStubServer.respondingAfter(Duration.ZERO, "정상 응답");
        OpenAiLlmClient client = new OpenAiLlmClient("test-key", stub.baseUrl(), CONNECT_TIMEOUT, Duration.ofSeconds(2));

        assertThat(client.complete("system", "user")).isEqualTo("정상 응답");
    }
}
