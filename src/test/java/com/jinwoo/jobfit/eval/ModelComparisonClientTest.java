package com.jinwoo.jobfit.eval;

import com.jinwoo.jobfit.domain.evaluation.client.JsonSchemaFormat;
import com.jinwoo.jobfit.eval.ModelComparisonClient.Outcome;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * 모델 비교 측정의 요청 파라미터와 실패 분류를 확인한다. 실제 OpenAI는 호출하지 않는다.
 */
class ModelComparisonClientTest {

    private static final JsonSchemaFormat SCHEMA = new JsonSchemaFormat("test", Map.of(
            "type", "object",
            "properties", Map.of(
                    "skills", Map.of("type", "array", "items", Map.of("type", "string")),
                    "years", Map.of("type", List.of("integer", "null"))),
            "required", List.of("skills", "years"),
            "additionalProperties", false));

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void gpt4o_sendsSameParametersAsService() {
        Map<String, Object> body = ModelComparisonCondition.GPT_4O.requestBody("s", "u", SCHEMA);

        assertThat(body).containsEntry("model", "gpt-4o").containsEntry("max_tokens", 2000)
                .containsEntry("temperature", 0).containsKey("response_format")
                .doesNotContainKeys("reasoning_effort", "max_completion_tokens");
    }

    @Test
    void lunaNone_sendsEffortNoneWithTemperatureZero() {
        Map<String, Object> body = ModelComparisonCondition.LUNA_NONE.requestBody("s", "u", null);

        assertThat(body).containsEntry("model", "gpt-6-luna").containsEntry("reasoning_effort", "none")
                .containsEntry("temperature", 0).containsEntry("max_completion_tokens", 2000)
                .doesNotContainKeys("max_tokens", "response_format");
    }

    @Test
    void lunaLow_omitsTemperature() {
        Map<String, Object> body = ModelComparisonCondition.LUNA_LOW.requestBody("s", "u", SCHEMA);

        assertThat(body).containsEntry("reasoning_effort", "low").containsEntry("max_completion_tokens", 2000)
                .doesNotContainKeys("temperature", "max_tokens");
    }

    @Test
    void classifiesValidResponseAsSuccess() {
        assertThat(classify(200, response("stop", "{\"skills\":[\"Java\"],\"years\":null}"))).isEqualTo(Outcome.SUCCESS);
    }

    @Test
    void classifiesHttpErrors() {
        assertThat(classify(429, "{}")).isEqualTo(Outcome.INFRA_429);
        assertThat(classify(503, "")).isEqualTo(Outcome.INFRA_5XX);
        assertThat(classify(400, "{}")).isEqualTo(Outcome.REQUEST_ERROR);
    }

    @Test
    void truncatedResponse_isLengthEvenIfContentIsEmptyOrBroken() {
        assertThat(classify(200, response("length", ""))).isEqualTo(Outcome.MODEL_LENGTH);
        assertThat(classify(200, response("length", "{\"skills\":["))).isEqualTo(Outcome.MODEL_LENGTH);
    }

    @Test
    void classifiesRefusal() {
        String body = "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":null,\"refusal\":\"거절\"}}]}";
        assertThat(classify(200, body)).isEqualTo(Outcome.MODEL_REFUSAL);
        assertThat(classify(200, response("content_filter", ""))).isEqualTo(Outcome.MODEL_REFUSAL);
    }

    @Test
    void classifiesSchemaViolations() {
        assertThat(classify(200, response("stop", ""))).isEqualTo(Outcome.MODEL_SCHEMA);
        assertThat(classify(200, response("stop", "JSON 아님"))).isEqualTo(Outcome.MODEL_SCHEMA);
        assertThat(classify(200, response("stop", "{\"skills\":[]}"))).isEqualTo(Outcome.MODEL_SCHEMA);
        assertThat(classify(200, response("stop", "{\"skills\":[1],\"years\":null}"))).isEqualTo(Outcome.MODEL_SCHEMA);
        assertThat(classify(200, response("stop", "{\"skills\":[],\"years\":1,\"extra\":1}"))).isEqualTo(Outcome.MODEL_SCHEMA);
    }

    @Test
    void costSeparatesCachedAndWrittenTokens() {
        var usage = objectMapper.readTree("""
                {"prompt_tokens": 1000000, "completion_tokens": 100000,
                 "prompt_tokens_details": {"cached_tokens": 400000, "cache_write_tokens": 500000}}""");

        // 일반 10만 × 0.1 + 캐시 40만 × 0.01 + 쓰기 50만 × 0.125 + 출력 10만 × 0.5 (100만 토큰당)
        assertThat(ModelComparisonCondition.LUNA_NONE.costUsd(usage)).isCloseTo(0.1265, within(1e-9));
        assertThat(ModelComparisonCondition.LUNA_NONE.costWithoutCacheUsd(usage)).isCloseTo(0.15, within(1e-9));
        assertThat(ModelComparisonCondition.GPT_4O.costUsd(objectMapper.createObjectNode())).isZero();
    }

    @Test
    void findsLongestTextCopiedFromPosting() {
        assertThat(ModelComparisonRunner.longestCommonSubstring("{\"a\":\"Java 기반 API 개발\"}", "우대:\nJava  기반\nAPI 개발 경험"))
                .isEqualTo("Java 기반 API 개발");
        assertThat(ModelComparisonRunner.longestCommonSubstring(null, "본문")).isEmpty();
    }

    private Outcome classify(int status, String body) {
        return ModelComparisonClient.classify(objectMapper, status, body, SCHEMA);
    }

    private String response(String finishReason, String content) {
        return objectMapper.writeValueAsString(Map.of("choices", List.of(Map.of(
                "finish_reason", finishReason, "message", Map.of("content", content)))));
    }
}
