package com.jinwoo.jobfit.domain.instant.dto;

import com.jinwoo.jobfit.domain.evaluation.dto.EvaluationResponse;
import com.jinwoo.jobfit.domain.evaluation.vo.ExtractionFailureReason;

/**
 * 즉석 평가 응답. evaluation은 기존 평가 응답과 같은 형태(판정·점수·근거)다.
 * LLM 추출이 실패해도 정규식 fallback으로 판정한 결과를 200으로 돌려주고, 실패 이유는 fallbackReason으로 구분한다.
 */
public record InstantEvaluationResponse(
        EvaluationResponse evaluation,
        boolean extractionFallback,
        ExtractionFailureReason fallbackReason
) {
    public static InstantEvaluationResponse of(EvaluationResponse evaluation, ExtractionFailureReason fallbackReason) {
        return new InstantEvaluationResponse(evaluation, fallbackReason != null, fallbackReason);
    }
}
