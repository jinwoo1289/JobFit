package com.jinwoo.jobfit.domain.evaluation.client;

// OpenAI 응답의 usage. 응답에 값이 없으면 0이 아니라 null로 둔다(0 토큰과 "모름"을 구분하기 위해).
public record LlmUsage(Integer promptTokens, Integer completionTokens, Integer cachedTokens) {

    public static LlmUsage unknown() {
        return new LlmUsage(null, null, null);
    }
}
