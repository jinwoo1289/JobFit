package com.jinwoo.jobfit.domain.evaluation.vo;

// 캐시를 읽거나 쓰지 않은 평가 결과와, 그 평가에 쓴 추출의 실패 이유(성공이면 null).
public record UncachedEvaluation(
        EvaluationResult result,
        ExtractionFailureReason extractionFailureReason
) {
}
