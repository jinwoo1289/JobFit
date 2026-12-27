package com.jinwoo.jobfit.eval;

import com.jinwoo.jobfit.domain.evaluation.client.JsonSchemaFormat;
import tools.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 모델 비교 조건. 프롬프트·스키마는 같고 모델과 요청 파라미터만 다르다.
 * GPT_4O는 서비스(OpenAiLlmClient)가 보내는 파라미터와 같아야 한다.
 */
enum ModelComparisonCondition {

    GPT_4O("gpt-4o", "gpt-4o", null, 0, "max_tokens", gpt4oPrice()),
    LUNA_NONE("luna-none", "gpt-6-luna", "none", 0, "max_completion_tokens", lunaPrice()),
    // reasoning effort가 none이 아니면 temperature를 보내지 않는다(OpenAI 이전 가이드).
    LUNA_LOW("luna-low", "gpt-6-luna", "low", null, "max_completion_tokens", lunaPrice());

    private static final int MAX_TOKENS = 2000;

    final String label;
    private final String model;
    private final String reasoningEffort;
    private final Integer temperature;
    private final String maxTokensParameter;
    private final Price price;

    ModelComparisonCondition(String label, String model, String reasoningEffort, Integer temperature, String maxTokensParameter,
                             Price price) {
        this.label = label;
        this.model = model;
        this.reasoningEffort = reasoningEffort;
        this.temperature = temperature;
        this.maxTokensParameter = maxTokensParameter;
        this.price = price;
    }

    static ModelComparisonCondition of(String label) {
        return Arrays.stream(values()).filter(c -> c.label.equals(label)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("알 수 없는 조건: " + label));
    }

    // 메시지·스키마를 뺀 파라미터. 결과 파일에도 이 값을 남긴다.
    Map<String, Object> parameters() {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("model", model);
        parameters.put(maxTokensParameter, MAX_TOKENS);
        if (temperature != null) {
            parameters.put("temperature", temperature);
        }
        if (reasoningEffort != null) {
            parameters.put("reasoning_effort", reasoningEffort);
        }
        return parameters;
    }

    // 실제 청구 기준 비용(달러). 캐시 읽기·쓰기 토큰은 일반 입력과 단가가 다르다. usage가 없으면(인프라 오류 등) 0이다.
    double costUsd(JsonNode usage) {
        int prompt = usage.path("prompt_tokens").asInt(0);
        int cached = usage.at("/prompt_tokens_details/cached_tokens").asInt(0);
        int written = usage.at("/prompt_tokens_details/cache_write_tokens").asInt(0);
        int completion = usage.path("completion_tokens").asInt(0);
        return ((prompt - cached - written) * price.input() + cached * price.cachedInput()
                + written * price.cacheWrite() + completion * price.output()) / 1_000_000;
    }

    // 프롬프트 캐시가 전혀 없었다고 가정한 비용(달러).
    double costWithoutCacheUsd(JsonNode usage) {
        return (usage.path("prompt_tokens").asInt(0) * price.input()
                + usage.path("completion_tokens").asInt(0) * price.output()) / 1_000_000;
    }

    // 100만 토큰당 달러. OpenAI 모델 페이지의 표준 단가(2026-12-27 확인).
    private record Price(double input, double cachedInput, double cacheWrite, double output) {
    }

    private static Price gpt4oPrice() {
        // 캐시 쓰기 단가가 따로 없어 일반 입력 단가로 둔다.
        return new Price(2.5, 1.25, 2.5, 10);
    }

    private static Price lunaPrice() {
        return new Price(0.1, 0.01, 0.125, 0.5);
    }

    Map<String, Object> requestBody(String systemPrompt, String userPrompt, JsonSchemaFormat schema) {
        Map<String, Object> body = parameters();
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)));
        if (schema != null) {
            body.put("response_format", Map.of(
                    "type", "json_schema",
                    "json_schema", Map.of("name", schema.name(), "strict", true, "schema", schema.schema())));
        }
        return body;
    }
}
