package com.jinwoo.jobfit.domain.instant.service;

import com.jinwoo.jobfit.domain.evaluation.dto.EvaluationResponse;
import com.jinwoo.jobfit.domain.evaluation.service.EvaluationService;
import com.jinwoo.jobfit.domain.evaluation.vo.DeadlineStatus;
import com.jinwoo.jobfit.domain.evaluation.vo.UncachedEvaluation;
import com.jinwoo.jobfit.domain.instant.dto.InstantEvaluationRequest;
import com.jinwoo.jobfit.domain.instant.dto.InstantEvaluationResponse;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.user.entity.EvaluationWeight;
import com.jinwoo.jobfit.domain.user.entity.UserCertificate;
import com.jinwoo.jobfit.domain.user.entity.UserProfile;
import com.jinwoo.jobfit.domain.user.entity.UserProject;
import com.jinwoo.jobfit.domain.user.entity.UserSkill;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 즉석 평가. 요청으로 받은 공고·프로필을 영속화하지 않는 임시 엔티티로만 만들어 평가하고, DB에 아무것도 쓰지 않는다.
 * 트랜잭션을 열지 않는다(읽을 데이터도, 쓸 데이터도 없다).
 */
@Service
@RequiredArgsConstructor
public class InstantEvaluationService {

    private final EvaluationService evaluationService;
    private final InstantEvaluationRateLimiter rateLimiter;
    private final Clock clock;

    public InstantEvaluationResponse evaluate(InstantEvaluationRequest request, String clientIp) {
        // 입력 검증(400)을 통과한 요청만 여기 온다. LLM 호출 전에 횟수를 차감하므로 추출이 실패한 요청도 1회로 센다.
        rateLimiter.acquire(clientIp);

        UserProfile userProfile = request.toUserProfile();
        List<UserSkill> skills = request.profile().toSkillEntities(userProfile);
        List<UserProject> projects = nullToEmpty(request.profile().projects()).stream()
                .map(project -> project.toEntity(userProfile))
                .toList();
        List<UserCertificate> certificates = nullToEmpty(request.profile().certificates()).stream()
                .map(certificate -> certificate.toEntity(userProfile))
                .toList();
        EvaluationWeight evaluationWeight = request.weights().toEntity(userProfile);
        JobPosting jobPosting = request.toJobPosting();

        UncachedEvaluation evaluation = evaluationService.evaluateWithoutCache(
                userProfile, skills, projects, certificates, evaluationWeight, jobPosting);

        DeadlineStatus deadlineStatus = DeadlineStatus.of(jobPosting.getExpirationAt(), LocalDateTime.now(clock));
        EvaluationResponse response = EvaluationResponse.from(evaluation.result(), jobPosting, null, deadlineStatus);
        return InstantEvaluationResponse.of(response, evaluation.extractionFailureReason());
    }

    private static <T> List<T> nullToEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
