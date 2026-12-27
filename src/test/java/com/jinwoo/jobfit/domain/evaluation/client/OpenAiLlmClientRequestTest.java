package com.jinwoo.jobfit.domain.evaluation.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * OpenAI에 보내는 요청 본문을 로컬 스텁 서버로 확인한다. 실제 OpenAI는 호출하지 않는다.
 * 모델 비교(eval/model-comparison)에서 합격한 조건(luna-none)과 같은 파라미터여야 측정 결과가 서비스에도 맞는다.
 */
class OpenAiLlmClientRequestTest {

    private OpenAiStubServer stub;

    @BeforeEach
    void startStub() {
        stub = OpenAiStubServer.respondingAfter(Duration.ZERO, "응답");
    }

    @AfterEach
    void stopStub() {
        stub.close();
    }

    @Test
    void request_usesLunaWithoutReasoning() {
        client().completeWithUsage("system", "user", null);

        JsonNode body = requestBody();
        assertThat(body.path("model").asString("")).isEqualTo("gpt-6-luna");
        assertThat(body.path("reasoning_effort").asString("")).isEqualTo("none");
        assertThat(body.path("temperature").asInt(-1)).isZero();
        assertThat(body.has("response_format")).isFalse();
    }

    @Test
    void request_limitsOutputWithMaxCompletionTokens_notMaxTokens() {
        client().completeWithUsage("system", "user", null);

        JsonNode body = requestBody();
        assertThat(body.path("max_completion_tokens").asInt(-1)).isEqualTo(2000);
        assertThat(body.has("max_tokens")).isFalse();
    }

    @Test
    void request_withSchema_sendsStrictJsonSchema() {
        client().completeWithUsage("system", "user", new JsonSchemaFormat("test_schema", Map.of("type", "object")));

        JsonNode format = requestBody().path("response_format");
        assertThat(format.path("type").asString("")).isEqualTo("json_schema");
        assertThat(format.at("/json_schema/name").asString("")).isEqualTo("test_schema");
        assertThat(format.at("/json_schema/strict").asBoolean(false)).isTrue();
    }

    private JsonNode requestBody() {
        return new ObjectMapper().readTree(stub.lastRequestBody());
    }

    private OpenAiLlmClient client() {
        return new OpenAiLlmClient("test-key", stub.baseUrl(), Duration.ofSeconds(1), Duration.ofSeconds(2));
    }
}
