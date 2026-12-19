package com.jinwoo.jobfit.domain.evaluation.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OpenAI 응답의 usage(토큰 수)를 읽는지 로컬 스텁 서버로 확인한다. 실제 OpenAI는 호출하지 않는다.
 */
class OpenAiLlmClientUsageTest {

    private OpenAiStubServer stub;

    @AfterEach
    void stopStub() {
        if (stub != null) {
            stub.close();
        }
    }

    @Test
    void completeWithUsage_parsesPromptCompletionAndCachedTokens() {
        stub = OpenAiStubServer.respondingWithJson("""
                {"choices":[{"message":{"content":"응답"}}],
                 "usage":{"prompt_tokens":1200,"completion_tokens":340,"total_tokens":1540,
                          "prompt_tokens_details":{"cached_tokens":1024}}}
                """);

        LlmCompletion completion = client().completeWithUsage("system", "user", null);

        assertThat(completion.content()).isEqualTo("응답");
        assertThat(completion.usage()).isEqualTo(new LlmUsage(1200, 340, 1024));
    }

    @Test
    void completeWithUsage_withoutCachedTokenDetails_leavesCachedTokensNull() {
        stub = OpenAiStubServer.respondingWithJson("""
                {"choices":[{"message":{"content":"응답"}}],
                 "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
                """);

        LlmCompletion completion = client().completeWithUsage("system", "user", null);

        assertThat(completion.usage()).isEqualTo(new LlmUsage(10, 5, null));
    }

    @Test
    void completeWithUsage_withoutUsage_leavesAllTokensNullInsteadOfZero() {
        stub = OpenAiStubServer.respondingAfter(Duration.ZERO, "응답");

        LlmCompletion completion = client().completeWithUsage("system", "user", null);

        assertThat(completion.content()).isEqualTo("응답");
        assertThat(completion.usage()).isEqualTo(new LlmUsage(null, null, null));
    }

    @Test
    void complete_stillReturnsContentOnly() {
        stub = OpenAiStubServer.respondingWithJson("""
                {"choices":[{"message":{"content":"응답"}}],"usage":{"prompt_tokens":1,"completion_tokens":1}}
                """);

        assertThat(client().complete("system", "user")).isEqualTo("응답");
    }

    private OpenAiLlmClient client() {
        return new OpenAiLlmClient("test-key", stub.baseUrl(), Duration.ofSeconds(1), Duration.ofSeconds(2));
    }
}
