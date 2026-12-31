package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.dto.EvaluationResponse;
import com.jinwoo.jobfit.domain.evaluation.vo.DeadlineStatus;
import com.jinwoo.jobfit.domain.evaluation.vo.EvaluationResult;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.exception.JobPostingNotFoundException;
import com.jinwoo.jobfit.domain.job.repository.JobPostingRepository;
import com.jinwoo.jobfit.domain.user.entity.EvaluationWeight;
import com.jinwoo.jobfit.domain.user.entity.JobApplication;
import com.jinwoo.jobfit.domain.user.entity.UserCertificate;
import com.jinwoo.jobfit.domain.user.entity.UserProfile;
import com.jinwoo.jobfit.domain.user.entity.UserProject;
import com.jinwoo.jobfit.domain.user.entity.UserSkill;
import com.jinwoo.jobfit.domain.user.exception.UserProfileNotFoundException;
import com.jinwoo.jobfit.domain.user.repository.EvaluationWeightRepository;
import com.jinwoo.jobfit.domain.user.repository.JobApplicationRepository;
import com.jinwoo.jobfit.domain.user.repository.UserCertificateRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProfileRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProjectRepository;
import com.jinwoo.jobfit.domain.user.repository.UserSkillRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class EvaluationQueryService {

    // 화면은 이 순서를 그대로 보여 주고 다시 정렬하지 않는다. 묶음 안에서는 종합 점수 내림차순이고, 지원 여부는 순서에 넣지 않는다.
    private static final Comparator<EvaluationResponse> LIST_ORDER = Comparator
            .comparingInt(EvaluationQueryService::groupOrder)
            .thenComparing(Comparator.comparingDouble(EvaluationResponse::totalScore).reversed());

    private final EvaluationService evaluationService;
    private final UserProfileRepository userProfileRepository;
    private final UserSkillRepository userSkillRepository;
    private final UserProjectRepository userProjectRepository;
    private final UserCertificateRepository userCertificateRepository;
    private final EvaluationWeightRepository evaluationWeightRepository;
    private final JobPostingRepository jobPostingRepository;
    private final JobApplicationRepository jobApplicationRepository;
    private final Clock clock;

    public List<EvaluationResponse> evaluateAll(Long userProfileId) {
        UserProfile userProfile = getUserProfile(userProfileId);
        List<UserSkill> skills = userSkillRepository.findByUserProfileId(userProfileId);
        List<UserProject> projects = userProjectRepository.findByUserProfileId(userProfileId);
        List<UserCertificate> certificates = userCertificateRepository.findByUserProfileId(userProfileId);
        EvaluationWeight evaluationWeight = getEvaluationWeight(userProfileId);
        LlmCallBreaker breaker = new LlmCallBreaker();
        Map<Long, LocalDateTime> appliedAtByJobPostingId = jobApplicationRepository.findByUserProfileId(userProfileId).stream()
                .collect(Collectors.toMap(application -> application.getJobPosting().getId(), JobApplication::getAppliedAt));

        return jobPostingRepository.findAll().stream()
                .map(jobPosting -> evaluate(userProfile, skills, projects, certificates, evaluationWeight, jobPosting, breaker,
                        appliedAtByJobPostingId.get(jobPosting.getId())))
                .sorted(LIST_ORDER)
                .toList();
    }

    // 적합(필수 기술로 비교) → 적합(필수 기술 미확인) → 정보 부족 → 지원 불가
    private static int groupOrder(EvaluationResponse response) {
        return switch (response.verdict()) {
            case FIT -> response.limitedComparison() ? 1 : 0;
            case INSUFFICIENT_INFO -> 2;
            case UNFIT -> 3;
        };
    }

    public EvaluationResponse evaluateOne(Long userProfileId, Long jobPostingId) {
        UserProfile userProfile = getUserProfile(userProfileId);
        List<UserSkill> skills = userSkillRepository.findByUserProfileId(userProfileId);
        List<UserProject> projects = userProjectRepository.findByUserProfileId(userProfileId);
        List<UserCertificate> certificates = userCertificateRepository.findByUserProfileId(userProfileId);
        EvaluationWeight evaluationWeight = getEvaluationWeight(userProfileId);
        JobPosting jobPosting = jobPostingRepository.findById(jobPostingId)
                .orElseThrow(() -> new JobPostingNotFoundException("공고를 찾을 수 없습니다. id=" + jobPostingId));

        LocalDateTime appliedAt = jobApplicationRepository.findByUserProfileIdAndJobPostingId(userProfileId, jobPostingId)
                .map(JobApplication::getAppliedAt)
                .orElse(null);

        return evaluate(userProfile, skills, projects, certificates, evaluationWeight, jobPosting, new LlmCallBreaker(), appliedAt);
    }

    private EvaluationResponse evaluate(UserProfile userProfile,
                                         List<UserSkill> skills,
                                         List<UserProject> projects,
                                         List<UserCertificate> certificates,
                                         EvaluationWeight evaluationWeight,
                                         JobPosting jobPosting,
                                         LlmCallBreaker breaker,
                                         LocalDateTime appliedAt) {
        // 지원 여부는 평가(추출·근거 생성·캐시 키)에 넘기지 않고 응답에만 붙인다. 체크를 바꿔도 LLM 재호출이 일어나지 않게 하기 위함.
        EvaluationResult result = evaluationService.evaluate(
                userProfile, skills, projects, certificates, evaluationWeight, jobPosting, breaker);
        // 마감 임박 여부도 응답에만 붙인다. 마감 판정과 같은 clock을 써서 고정 시각 테스트에서도 일관되게 한다.
        DeadlineStatus deadlineStatus = DeadlineStatus.of(jobPosting.getExpirationAt(), LocalDateTime.now(clock));
        return EvaluationResponse.from(result, jobPosting, appliedAt, deadlineStatus);
    }

    private UserProfile getUserProfile(Long id) {
        return userProfileRepository.findById(id)
                .orElseThrow(() -> new UserProfileNotFoundException("프로필을 찾을 수 없습니다. id=" + id));
    }

    private EvaluationWeight getEvaluationWeight(Long id) {
        return evaluationWeightRepository.findByUserProfileId(id)
                .orElseThrow(() -> new UserProfileNotFoundException("프로필을 찾을 수 없습니다. id=" + id));
    }
}
