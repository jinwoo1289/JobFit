package com.jinwoo.jobfit.domain.evaluation.vo;

// LLM 요건 추출이 실패해 정규식 fallback을 쓴 이유. 화면에서 "시간 초과"와 "AI 오류"를 다른 문구로 안내하는 데 쓴다.
public enum ExtractionFailureReason {
    TIMEOUT,
    LLM_ERROR
}
