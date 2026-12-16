package com.jinwoo.jobfit.domain.evaluation.exception;

/**
 * LLM 호출이 connect/read 타임아웃을 넘긴 경우. 기존 LlmResponseException 처리(502 매핑, 장애 처리 흐름)를 그대로 타되,
 * 로그·테스트에서 응답 이상과 타임아웃을 구분하기 위해 하위 타입으로 둔다.
 */
public class LlmTimeoutException extends LlmResponseException {
    public LlmTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
