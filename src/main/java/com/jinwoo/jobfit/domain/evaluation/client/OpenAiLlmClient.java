package com.jinwoo.jobfit.domain.evaluation.client;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmResponseException;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class OpenAiLlmClient implements LlmClient {

    private static final String CHAT_COMPLETIONS_URL = "https://api.openai.com/v1/chat/completions";
    // gpt-4o API 종료(2027-01-14)로 교체했다. 파라미터는 정답셋 비교에서 합격한 조건(luna-none)과 같다: eval/model-comparison/README.md
    // 캐시 키에 모델이 없으므로, 모델을 바꾸면 추출·근거 프롬프트 버전도 함께 올려야 옛 모델의 캐시가 남지 않는다.
    public static final String MODEL = "gpt-6-luna";
    private static final String REASONING_EFFORT = "none";
    private static final int MAX_COMPLETION_TOKENS = 2000;

    private final RestClient restClient;

    // 타임아웃 값과 근거는 application.properties(jobfit.llm.openai.*) 참고.
    @Autowired
    public OpenAiLlmClient(@Value("${OPENAI_API_KEY}") String apiKey,
                           @Value("${jobfit.llm.openai.connect-timeout}") Duration connectTimeout,
                           @Value("${jobfit.llm.openai.read-timeout}") Duration readTimeout) {
        this(apiKey, CHAT_COMPLETIONS_URL, connectTimeout, readTimeout);
    }

    // baseUrl을 받는 생성자는 테스트에서 로컬 스텁 서버로 응답 지연을 재현하기 위해 열어 둔다.
    public OpenAiLlmClient(String apiKey, String baseUrl, Duration connectTimeout, Duration readTimeout) {
        // 타임아웃이 없으면 OpenAI가 응답하지 않을 때 요청 스레드가 무한정 기다린다.
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        // read 타임아웃은 요청 전송부터의 전체 대기 시간이다(spring-web 7.0.8 JdkClientHttpRequest: 만료 시 응답 대기 취소, 본문 수신 중이면 스트림을 닫음).
        // 본문 수신 중 만료되면 HttpTimeoutException이 아닌 RestClientException(IOException: closed)이 나 LlmTimeoutException으로 분류되지 않는다. 스트리밍 전환 시 재검토.
        requestFactory.setReadTimeout(readTimeout);

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Override
    public String complete(String systemPrompt, String userPrompt) {
        return completeWithUsage(systemPrompt, userPrompt, null).content();
    }

    // 프롬프트 지시만으로는 필드 누락(예: jobCategory)을 막지 못해, 스키마를 API 레벨에서 강제한다.
    @Override
    public String complete(String systemPrompt, String userPrompt, JsonSchemaFormat responseSchema) {
        return completeWithUsage(systemPrompt, userPrompt, responseSchema).content();
    }

    // 응답 content와 usage(토큰 수)를 함께 돌려준다. 호출 기록(RecordingLlmClient)이 쓴다.
    // responseSchema가 null이면 스키마 없는 일반 호출이다.
    public LlmCompletion completeWithUsage(String systemPrompt, String userPrompt, JsonSchemaFormat responseSchema) {
        Map<String, Object> requestBody = baseRequestBody(systemPrompt, userPrompt);
        if (responseSchema == null) {
            return request(requestBody);
        }
        requestBody.put("response_format", Map.of(
                "type", "json_schema",
                "json_schema", Map.of(
                        "name", responseSchema.name(),
                        "strict", true,
                        "schema", responseSchema.schema()
                )
        ));
        return request(requestBody);
    }

    private Map<String, Object> baseRequestBody(String systemPrompt, String userPrompt) {
        Map<String, Object> requestBody = new LinkedHashMap<>();
        requestBody.put("model", MODEL);
        requestBody.put("reasoning_effort", REASONING_EFFORT);
        requestBody.put("max_completion_tokens", MAX_COMPLETION_TOKENS);
        requestBody.put("temperature", 0);
        requestBody.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        ));
        return requestBody;
    }

    private LlmCompletion request(Map<String, Object> requestBody) {
        ChatCompletionResponse response;
        try {
            response = restClient.post()
                    .body(requestBody)
                    .retrieve()
                    .body(ChatCompletionResponse.class);
        } catch (ResourceAccessException e) {
            // 타임아웃만 구분해 감싼다. 연결 거부 등 다른 I/O 오류는 기존처럼 그대로 던진다.
            if (isTimeout(e)) {
                throw new LlmTimeoutException("OpenAI 호출 시간을 초과했습니다(connect/read 타임아웃): " + e.getMessage(), e);
            }
            throw e;
        }

        if (response == null || response.choices() == null || response.choices().isEmpty()) {
            throw new LlmResponseException("OpenAI 응답에 choices가 없습니다.");
        }

        String content = response.choices().get(0).message().content();
        log.info("OpenAI raw content: {}", content); // 임시
        if (content == null || content.isBlank()) {
            throw new LlmResponseException("OpenAI 응답 content가 비어 있습니다.");
        }

        return new LlmCompletion(content, toUsage(response.usage()));
    }

    private static LlmUsage toUsage(ChatCompletionResponse.Usage usage) {
        if (usage == null) {
            return LlmUsage.unknown();
        }
        Integer cachedTokens = usage.promptTokensDetails() == null ? null : usage.promptTokensDetails().cachedTokens();
        return new LlmUsage(usage.promptTokens(), usage.completionTokens(), cachedTokens);
    }

    // JDK HttpClient는 connect 타임아웃에 HttpConnectTimeoutException, read 타임아웃에 HttpTimeoutException을 던진다
    // (전자는 후자의 하위 타입). 다른 request factory로 바꿀 때를 대비해 SocketTimeoutException도 본다.
    private static boolean isTimeout(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private record ChatCompletionResponse(List<Choice> choices, Usage usage) {
        private record Choice(Message message) {
            private record Message(String content) {
            }
        }

        private record Usage(@JsonProperty("prompt_tokens") Integer promptTokens,
                             @JsonProperty("completion_tokens") Integer completionTokens,
                             @JsonProperty("prompt_tokens_details") PromptTokensDetails promptTokensDetails) {
            private record PromptTokensDetails(@JsonProperty("cached_tokens") Integer cachedTokens) {
            }
        }
    }
}
