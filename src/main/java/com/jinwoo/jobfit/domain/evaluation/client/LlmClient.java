package com.jinwoo.jobfit.domain.evaluation.client;

import com.jinwoo.jobfit.domain.evaluation.vo.LlmCallTag;

public interface LlmClient {
    String complete(String systemPrompt, String userPrompt);

    // 응답 형식을 JSON 스키마로 강제해야 하는 호출용. 구조화 출력을 지원하지 않는 구현(테스트 대역 등)은
    // 스키마 없이 일반 호출로 대체한다.
    default String complete(String systemPrompt, String userPrompt, JsonSchemaFormat responseSchema) {
        return complete(systemPrompt, userPrompt);
    }

    // 호출 기록(RecordingLlmClient)에 남길 호출 종류·프롬프트 버전·공고 ID를 함께 넘기는 호출.
    // 기록하지 않는 구현(테스트 대역 등)은 태그를 무시하고 태그 없는 호출로 대체한다.
    default String complete(String systemPrompt, String userPrompt, LlmCallTag tag) {
        return complete(systemPrompt, userPrompt);
    }

    default String complete(String systemPrompt, String userPrompt, JsonSchemaFormat responseSchema, LlmCallTag tag) {
        return complete(systemPrompt, userPrompt, responseSchema);
    }
}
