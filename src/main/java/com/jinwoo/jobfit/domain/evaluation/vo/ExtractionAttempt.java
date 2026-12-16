package com.jinwoo.jobfit.domain.evaluation.vo;

// 캐시를 거치지 않은 추출 한 번의 결과. 실패했으면 extraction은 정규식 fallback 결과이고 failureReason이 채워진다.
public record ExtractionAttempt(
        JobRequirementExtraction extraction,
        ExtractionFailureReason failureReason
) {
    public static ExtractionAttempt success(JobRequirementExtraction extraction) {
        return new ExtractionAttempt(extraction, null);
    }

    public static ExtractionAttempt fallback(JobRequirementExtraction extraction, ExtractionFailureReason failureReason) {
        return new ExtractionAttempt(extraction, failureReason);
    }

    public boolean fallbackUsed() {
        return failureReason != null;
    }
}
