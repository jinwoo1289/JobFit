package com.jinwoo.jobfit.eval;

import com.jinwoo.jobfit.domain.evaluation.client.JsonSchemaFormat;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 모델 비교 조건. 프롬프트·스키마는 같고 모델과 요청 파라미터만 다르다.
 * GPT_4O는 서비스(OpenAiLlmClient)가 보내는 파라미터와 같아야 한다.
 */
enum ModelComparisonCondition {

    GPT_4O("gpt-4o", "gpt-4o", null, 0, "max_tokens"),
    LUNA_NONE("luna-none", "gpt-6-luna", "none", 0, "max_completion_tokens"),
    // reasoning effort가 none이 아니면 temperature를 보내지 않는다(OpenAI 이전 가이드).
    LUNA_LOW("luna-low", "gpt-6-luna", "low", null, "max_completion_tokens");

    private static final int MAX_TOKENS = 2000;

    final String label;
    private final String model;
    private final String reasoningEffort;
    private final Integer temperature;
    private final String maxTokensParameter;

    ModelComparisonCondition(String label, String model, String reasoningEffort, Integer temperature, String maxTokensParameter) {
        this.label = label;
        this.model = model;
        this.reasoningEffort = reasoningEffort;
        this.temperature = temperature;
        this.maxTokensParameter = maxTokensParameter;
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
