package com.jinwoo.jobfit.domain.instant.dto;

import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import com.jinwoo.jobfit.domain.user.dto.EvaluationWeightRequest;
import com.jinwoo.jobfit.domain.user.dto.UserProfileUpdateRequest;
import com.jinwoo.jobfit.domain.user.entity.UserProfile;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 즉석 평가 요청. 공고와 프로필을 모두 요청에 담아 보내며, 서버는 어느 것도 저장하지 않는다.
 * 프로필은 프론트의 프로필 입력 폼이 만드는 값과 같은 UserProfileUpdateRequest를 그대로 받는다(보유 기술 정규화 규칙 공유).
 */
public record InstantEvaluationRequest(
        // 화면 표시와 원문 확인용. 서버는 이 URL에 접속하지 않는다.
        @NotBlank @Size(max = 1000) @Pattern(regexp = "^https?://\\S+$", message = "http 또는 https 링크여야 합니다.")
        String originalUrl,
        @Size(max = 200) String companyName,
        @Size(max = 300) String title,
        // 공고에 적힌 경력 조건(예: "신입", "경력 3년 이상"). LLM 추출이 실패했을 때 정규식 fallback이 읽는 유일한 값이다.
        @Size(max = 100) String experienceLevel,
        // 한국어 텍스트 공고는 대개 2~6천 자. 1만 자는 gpt-4o 입력 약 7~10k 토큰으로, 크레딧 상한을 위한 값이다.
        @NotBlank @Size(max = MAX_DESCRIPTION_LENGTH) String description,
        @NotNull @Valid UserProfileUpdateRequest profile,
        @NotNull @Valid EvaluationWeightRequest weights
) {
    public static final int MAX_DESCRIPTION_LENGTH = 10_000;

    // 영속화하지 않는 임시 공고. id가 없고 마감일도 없으므로 마감 판정은 통과한다.
    public JobPosting toJobPosting() {
        return new JobPosting(JobSource.OTHER, null, blankToEmpty(companyName), blankToEmpty(title), originalUrl,
                null, blankToNull(experienceLevel), null, null, description, null, null);
    }

    // 영속화하지 않는 임시 프로필
    public UserProfile toUserProfile() {
        return new UserProfile(profile.desiredJob(), profile.careerLevel(), profile.yearsOfExperience(),
                profile.desiredLocation(), profile.employmentTypes());
    }

    private static String blankToEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
