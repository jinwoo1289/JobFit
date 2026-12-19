package com.jinwoo.jobfit.domain.evaluation.entity;

// 실패한 LLM 호출의 분류. 예외 메시지는 저장하지 않는다(HTTP 오류 메시지에 응답 본문이 섞일 수 있다).
public enum LlmCallErrorType {
    TIMEOUT,
    HTTP_4XX,
    HTTP_5XX,
    // HTTP는 성공했지만 choices·content가 비어 있음
    EMPTY_RESPONSE,
    // 연결 거부 등 타임아웃이 아닌 네트워크 오류
    IO_ERROR,
    OTHER
}
