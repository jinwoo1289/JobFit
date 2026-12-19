package com.jinwoo.jobfit.domain.evaluation.vo;

import com.jinwoo.jobfit.domain.evaluation.entity.LlmCallType;

/**
 * 기록 래퍼가 스스로 알 수 없는 호출 정보. 호출하는 쪽(추출기·근거 생성기)이 넘긴다.
 * jobPostingId는 저장하지 않는 임시 공고(즉석 평가)면 null이다.
 */
public record LlmCallTag(LlmCallType callType, int promptVersion, Long jobPostingId) {
}
