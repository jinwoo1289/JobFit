package com.jinwoo.jobfit.domain.instant.exception;

public class InstantEvaluationLimitExceededException extends RuntimeException {
    public InstantEvaluationLimitExceededException(String message) {
        super(message);
    }
}
