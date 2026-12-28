package com.jinwoo.jobfit.domain.evaluation.vo;

/**
 * 공고 본문의 섹션 종류.
 * COMBINED는 "자격 및 우대사항"처럼 필수와 우대가 섞인 제목이고, UNKNOWN은 아직 아는 제목이 나오지 않은 부분이다.
 */
public enum JobPostingSection {
    REQUIRED,
    PREFERRED,
    COMBINED,
    DUTY,
    TECH_STACK,
    ETC,
    UNKNOWN
}
