package com.jinwoo.jobfit.eval;

import com.jinwoo.jobfit.domain.evaluation.client.JsonSchemaFormat;
import com.jinwoo.jobfit.domain.evaluation.client.LlmClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

/**
 * 모델 비교 측정용 LLM 클라이언트. 서비스 클라이언트와 달리 응답 전체를 보관하고 실패를 원인별로 나눈다.
 * 호출 1번의 결과는 {@link #lastCall()}로 꺼낸다. 스레드 하나에서 차례로 부르는 것만 지원한다. 재시도하지 않는다.
 */
class ModelComparisonClient implements LlmClient {

    enum Outcome {
        SUCCESS,
        INFRA_NETWORK, INFRA_TIMEOUT, INFRA_429, INFRA_5XX,
        MODEL_LENGTH, MODEL_REFUSAL, MODEL_SCHEMA,
        // 429가 아닌 4xx. 파라미터나 인증 문제라 다시 불러도 같다.
        REQUEST_ERROR;

        boolean isInfra() {
            return name().startsWith("INFRA_");
        }
    }

    record Call(Outcome outcome, Integer httpStatus, long durationMs, String responseBody, String content, String error) {
    }

    private static final String CHAT_COMPLETIONS_URL = "https://api.openai.com/v1/chat/completions";
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final ModelComparisonCondition condition;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private Call lastCall;

    ModelComparisonClient(ModelComparisonCondition condition, ObjectMapper objectMapper, String apiKey,
                          Duration connectTimeout, Duration readTimeout) {
        this.condition = condition;
        this.objectMapper = objectMapper;
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(connectTimeout).build());
        requestFactory.setReadTimeout(readTimeout);
        this.restClient = RestClient.builder()
                .baseUrl(CHAT_COMPLETIONS_URL)
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .build();
    }

    // 직전 호출 결과. 호출이 일어나지 않았으면 null이다.
    Call lastCall() {
        return lastCall;
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        return complete(systemPrompt, userPrompt, (JsonSchemaFormat) null);
    }

    @Override
    public String complete(String systemPrompt, String userPrompt, JsonSchemaFormat schema) {
        lastCall = call(condition.requestBody(systemPrompt, userPrompt, schema), schema);
        if (lastCall.outcome() != Outcome.SUCCESS) {
            throw new IllegalStateException("모델 비교 호출 실패: " + lastCall.outcome());
        }
        return lastCall.content();
    }

    private Call call(Map<String, Object> requestBody, JsonSchemaFormat schema) {
        long startedAt = System.nanoTime();
        try {
            RawResponse response = restClient.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .exchange((request, res) -> new RawResponse(res.getStatusCode().value(),
                            new String(res.getBody().readAllBytes(), StandardCharsets.UTF_8)));
            long durationMs = (System.nanoTime() - startedAt) / NANOS_PER_MILLI;
            return new Call(classify(objectMapper, response.status(), response.body(), schema), response.status(),
                    durationMs, response.body(), contentOf(response.body()), null);
        } catch (ResourceAccessException e) {
            long durationMs = (System.nanoTime() - startedAt) / NANOS_PER_MILLI;
            return new Call(isTimeout(e) ? Outcome.INFRA_TIMEOUT : Outcome.INFRA_NETWORK, null, durationMs,
                    null, null, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private String contentOf(String body) {
        try {
            JsonNode content = objectMapper.readTree(body).at("/choices/0/message/content");
            return content.isString() ? content.asString() : null;
        } catch (JacksonException e) {
            return null;
        }
    }

    // 출력이 잘리면 JSON도 깨지므로, 잘림을 스키마 위반보다 먼저 본다.
    static Outcome classify(ObjectMapper objectMapper, int status, String body, JsonSchemaFormat schema) {
        if (status == 429) {
            return Outcome.INFRA_429;
        }
        if (status >= 500) {
            return Outcome.INFRA_5XX;
        }
        if (status != 200) {
            return Outcome.REQUEST_ERROR;
        }
        try {
            JsonNode choice = objectMapper.readTree(body).at("/choices/0");
            String finishReason = choice.path("finish_reason").asString("");
            if (finishReason.equals("length")) {
                return Outcome.MODEL_LENGTH;
            }
            if (finishReason.equals("content_filter") || choice.at("/message").hasNonNull("refusal")) {
                return Outcome.MODEL_REFUSAL;
            }
            JsonNode content = choice.at("/message/content");
            if (!content.isString() || content.asString().isBlank()) {
                return Outcome.MODEL_SCHEMA;
            }
            JsonNode parsed = objectMapper.readTree(content.asString());
            boolean valid = schema == null ? parsed.isObject() : matches(parsed, objectMapper.valueToTree(schema.schema()));
            return valid ? Outcome.SUCCESS : Outcome.MODEL_SCHEMA;
        } catch (JacksonException e) {
            return Outcome.MODEL_SCHEMA;
        }
    }

    // 추출 스키마가 쓰는 키워드(type, enum, items, properties, required, additionalProperties=false)만 본다.
    private static boolean matches(JsonNode value, JsonNode schema) {
        JsonNode type = schema.path("type");
        List<String> types = type.isArray()
                ? StreamSupport.stream(type.spliterator(), false).map(JsonNode::asString).toList()
                : List.of(type.asString());
        if (types.stream().noneMatch(t -> isType(value, t))) {
            return false;
        }
        if (schema.has("enum") && StreamSupport.stream(schema.get("enum").spliterator(), false).noneMatch(value::equals)) {
            return false;
        }
        if (value.isArray()) {
            return StreamSupport.stream(value.spliterator(), false).allMatch(v -> matches(v, schema.get("items")));
        }
        if (value.isObject()) {
            JsonNode properties = schema.get("properties");
            for (JsonNode name : schema.path("required")) {
                if (!value.has(name.asString())) {
                    return false;
                }
            }
            return value.properties().stream()
                    .allMatch(e -> properties.has(e.getKey()) && matches(e.getValue(), properties.get(e.getKey())));
        }
        return true;
    }

    private static boolean isType(JsonNode value, String type) {
        return switch (type) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isString();
            case "integer" -> value.isIntegralNumber();
            case "boolean" -> value.isBoolean();
            case "null" -> value.isNull();
            default -> throw new IllegalArgumentException("지원하지 않는 스키마 타입: " + type);
        };
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private record RawResponse(int status, String body) {
    }
}
