package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.dto.EvaluationResponse;
import com.jinwoo.jobfit.domain.evaluation.vo.EvaluationReasoning;
import com.jinwoo.jobfit.domain.evaluation.vo.EvaluationResult;
import com.jinwoo.jobfit.domain.evaluation.vo.EvaluationVerdict;
import com.jinwoo.jobfit.domain.evaluation.vo.RequiredSkillMatch;
import com.jinwoo.jobfit.domain.evaluation.vo.ScoreResult;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.repository.JobPostingRepository;
import com.jinwoo.jobfit.domain.user.entity.EvaluationWeight;
import com.jinwoo.jobfit.domain.user.entity.JobApplication;
import com.jinwoo.jobfit.domain.user.entity.UserProfile;
import com.jinwoo.jobfit.domain.user.repository.EvaluationWeightRepository;
import com.jinwoo.jobfit.domain.user.repository.JobApplicationRepository;
import com.jinwoo.jobfit.domain.user.repository.UserCertificateRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProfileRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProjectRepository;
import com.jinwoo.jobfit.domain.user.repository.UserSkillRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EvaluationQueryServiceTest {

    private static final Long PROFILE_ID = 1L;
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final RequiredSkillMatch NO_SKILL_MATCH = new RequiredSkillMatch(0, List.of(), List.of(), 0, 0);

    private final EvaluationService evaluationService = mock(EvaluationService.class);
    private final UserProfileRepository userProfileRepository = mock(UserProfileRepository.class);
    private final UserSkillRepository userSkillRepository = mock(UserSkillRepository.class);
    private final UserProjectRepository userProjectRepository = mock(UserProjectRepository.class);
    private final UserCertificateRepository userCertificateRepository = mock(UserCertificateRepository.class);
    private final EvaluationWeightRepository evaluationWeightRepository = mock(EvaluationWeightRepository.class);
    private final JobPostingRepository jobPostingRepository = mock(JobPostingRepository.class);
    private final JobApplicationRepository jobApplicationRepository = mock(JobApplicationRepository.class);

    private final EvaluationQueryService evaluationQueryService = new EvaluationQueryService(
            evaluationService, userProfileRepository, userSkillRepository, userProjectRepository,
            userCertificateRepository, evaluationWeightRepository, jobPostingRepository, jobApplicationRepository,
            Clock.fixed(LocalDateTime.of(2026, 11, 2, 15, 0).atZone(ZONE).toInstant(), ZONE));

    @Test
    void evaluateAll_marksOnlyAppliedPostingsWithTheirAppliedAt() {
        JobPosting appliedPosting = jobPosting(10L);
        JobPosting notAppliedPosting = jobPosting(20L);
        LocalDateTime appliedAt = LocalDateTime.of(2026, 11, 2, 11, 40);
        JobApplication application = mock(JobApplication.class);
        when(application.getJobPosting()).thenReturn(appliedPosting);
        when(application.getAppliedAt()).thenReturn(appliedAt);

        when(userProfileRepository.findById(PROFILE_ID)).thenReturn(Optional.of(mock(UserProfile.class)));
        when(evaluationWeightRepository.findByUserProfileId(PROFILE_ID)).thenReturn(Optional.of(mock(EvaluationWeight.class)));
        when(jobPostingRepository.findAll()).thenReturn(List.of(appliedPosting, notAppliedPosting));
        when(jobApplicationRepository.findByUserProfileId(PROFILE_ID)).thenReturn(List.of(application));
        when(evaluationService.evaluate(any(), anyList(), anyList(), anyList(), any(), eq(appliedPosting), any()))
                .thenReturn(fitResult(10L));
        when(evaluationService.evaluate(any(), anyList(), anyList(), anyList(), any(), eq(notAppliedPosting), any()))
                .thenReturn(fitResult(20L));

        Map<Long, EvaluationResponse> responses = evaluationQueryService.evaluateAll(PROFILE_ID).stream()
                .collect(Collectors.toMap(EvaluationResponse::jobPostingId, Function.identity()));

        assertThat(responses.get(10L).applied()).isTrue();
        assertThat(responses.get(10L).appliedAt()).isEqualTo(appliedAt);
        assertThat(responses.get(20L).applied()).isFalse();
        assertThat(responses.get(20L).appliedAt()).isNull();
    }

    @Test
    void evaluateAll_attachesDeadlineStatusByClock() {
        JobPosting imminentPosting = jobPosting(10L);
        LocalDateTime imminentDeadline = LocalDateTime.of(2026, 11, 4, 23, 59, 59);
        when(imminentPosting.getExpirationAt()).thenReturn(imminentDeadline);
        when(imminentPosting.getCloseType()).thenReturn(CloseType.FIXED_DATE);
        JobPosting farPosting = jobPosting(20L);
        when(farPosting.getExpirationAt()).thenReturn(LocalDateTime.of(2026, 11, 20, 23, 59, 59));

        when(userProfileRepository.findById(PROFILE_ID)).thenReturn(Optional.of(mock(UserProfile.class)));
        when(evaluationWeightRepository.findByUserProfileId(PROFILE_ID)).thenReturn(Optional.of(mock(EvaluationWeight.class)));
        when(jobPostingRepository.findAll()).thenReturn(List.of(imminentPosting, farPosting));
        when(evaluationService.evaluate(any(), anyList(), anyList(), anyList(), any(), eq(imminentPosting), any()))
                .thenReturn(fitResult(10L));
        when(evaluationService.evaluate(any(), anyList(), anyList(), anyList(), any(), eq(farPosting), any()))
                .thenReturn(fitResult(20L));

        Map<Long, EvaluationResponse> responses = evaluationQueryService.evaluateAll(PROFILE_ID).stream()
                .collect(Collectors.toMap(EvaluationResponse::jobPostingId, Function.identity()));

        assertThat(responses.get(10L).expirationAt()).isEqualTo(imminentDeadline);
        assertThat(responses.get(10L).closeType()).isEqualTo(CloseType.FIXED_DATE);
        assertThat(responses.get(10L).daysUntilDeadline()).isEqualTo(2);
        assertThat(responses.get(10L).deadlineImminent()).isTrue();
        assertThat(responses.get(20L).daysUntilDeadline()).isEqualTo(18);
        assertThat(responses.get(20L).deadlineImminent()).isFalse();
    }

    // 필수 기술을 찾지 못한 공고는 우대·자격증만으로 점수가 매겨져 다른 공고와 기준이 다르므로, 점수가 높아도 뒤에 둔다.
    @Test
    void evaluateAll_ordersByGroupThenScore() {
        Map<Long, EvaluationResult> results = new LinkedHashMap<>();
        results.put(1L, unfitResult(1L));
        results.put(2L, insufficientResult(2L));
        results.put(3L, preferenceOnlyResult(3L, 60.0));
        results.put(4L, fitResult(4L, 26.0));
        results.put(5L, preferenceOnlyResult(5L, 100.0));
        results.put(6L, fitResult(6L, 98.0));
        results.put(7L, insufficientResult(7L));
        results.put(8L, unfitResult(8L));

        List<EvaluationResponse> responses = evaluateAll(results, List.of());

        assertThat(responses).extracting(EvaluationResponse::jobPostingId)
                .containsExactly(6L, 4L, 5L, 3L, 2L, 7L, 1L, 8L);
        assertThat(responses).extracting(EvaluationResponse::limitedComparison)
                .containsExactly(false, false, true, true, false, false, false, false);
    }

    // 이전에는 화면이 판정(적합 → 정보 부족 → 지원 불가)과 점수로 정렬했다. 그 순서에서 필수 기술 미확인 공고만 자리를 옮기고,
    // 나머지끼리의 순서(동점 포함)와 모든 점수는 그대로여야 한다.
    @Test
    void evaluateAll_keepsPreviousOrderAndScoresExceptLimitedComparison() {
        Map<Long, EvaluationResult> results = new LinkedHashMap<>();
        double[] scores = {60.0, 91.1, 60.0, 26.0, 100.0, 60.0, 100.0};
        long id = 1;
        for (double score : scores) {
            results.put(id, fitResult(id++, score));
            results.put(id, preferenceOnlyResult(id++, score));
            results.put(id, unfitResult(id++));
            results.put(id, insufficientResult(id++));
        }
        Map<EvaluationVerdict, Integer> previousVerdictOrder = Map.of(
                EvaluationVerdict.FIT, 0, EvaluationVerdict.INSUFFICIENT_INFO, 1, EvaluationVerdict.UNFIT, 2);
        List<Long> previousOrder = results.values().stream()
                .sorted(Comparator.comparingDouble(EvaluationResult::totalScore).reversed())
                .sorted(Comparator.comparing((EvaluationResult result) -> previousVerdictOrder.get(result.verdict()))
                        .thenComparing(Comparator.comparingDouble(EvaluationResult::totalScore).reversed()))
                .map(EvaluationResult::jobPostingId)
                .toList();

        List<EvaluationResponse> responses = evaluateAll(results, List.of());

        List<Long> limited = responses.stream()
                .filter(EvaluationResponse::limitedComparison).map(EvaluationResponse::jobPostingId).toList();
        assertThat(limited).hasSize(scores.length)
                .containsExactlyElementsOf(previousOrder.stream().filter(limited::contains).toList());
        assertThat(responses.stream().map(EvaluationResponse::jobPostingId).filter(i -> !limited.contains(i)))
                .containsExactlyElementsOf(previousOrder.stream().filter(i -> !limited.contains(i)).toList());
        assertThat(responses).allSatisfy(response -> {
            EvaluationResult result = results.get(response.jobPostingId());
            assertThat(response.totalScore()).isEqualTo(result.totalScore());
            assertThat(response.skillScore()).isEqualTo(result.skillScore());
            assertThat(response.experienceScore()).isEqualTo(result.experienceScore());
            assertThat(response.preferenceScore()).isEqualTo(result.preferenceScore());
            assertThat(response.certificateScore()).isEqualTo(result.certificateScore());
            assertThat(response.verdict()).isEqualTo(result.verdict());
        });
    }

    @Test
    void evaluateAll_appliedPostings_doNotChangeOrder() {
        Map<Long, EvaluationResult> results = new LinkedHashMap<>();
        results.put(1L, fitResult(1L, 80.0));
        results.put(2L, fitResult(2L, 80.0));
        results.put(3L, preferenceOnlyResult(3L, 100.0));
        results.put(4L, preferenceOnlyResult(4L, 100.0));
        results.put(5L, unfitResult(5L));

        List<Long> before = evaluateAll(results, List.of()).stream().map(EvaluationResponse::jobPostingId).toList();
        List<EvaluationResponse> after = evaluateAll(results, List.of(2L, 4L, 5L));

        assertThat(after).extracting(EvaluationResponse::jobPostingId).containsExactlyElementsOf(before);
        assertThat(after).filteredOn(EvaluationResponse::applied)
                .extracting(EvaluationResponse::jobPostingId).containsExactlyInAnyOrder(2L, 4L, 5L);
    }

    @Test
    void limitedComparison_isTrueOnlyForFitWithoutSkillAndExperience() {
        ScoreResult preferenceOnly = scoreResult(true, false, true);
        ScoreResult certificateOnly = scoreResult(true, true, false);
        ScoreResult preferenceAndCertificate = scoreResult(true, false, false);
        ScoreResult withRequiredSkills = scoreResult(false, true, true);

        assertThat(fit(preferenceOnly).limitedComparison()).isTrue();
        assertThat(fit(certificateOnly).limitedComparison()).isTrue();
        assertThat(fit(preferenceAndCertificate).limitedComparison()).isTrue();
        assertThat(fit(withRequiredSkills).limitedComparison()).isFalse();
        // 우대만 있는 공고라도 지원 불가면 지금처럼 지원 불가로만 다룬다.
        assertThat(EvaluationResult.unfit(1L, preferenceOnly, List.of("사유"), List.of(), EvaluationReasoning.empty(),
                false, NO_SKILL_MATCH).limitedComparison()).isFalse();
        assertThat(insufficientResult(1L).limitedComparison()).isFalse();
    }

    // 지금은 기술과 경험이 항상 함께 제외된다. 제외 규칙이 갈라져도 둘 중 하나로 비교했으면 필수 기술로 비교한 공고로 본다.
    @Test
    void limitedComparison_isFalseWhenOnlyOneOfSkillAndExperienceIsExcluded() {
        ScoreResult onlySkillExcluded = new ScoreResult(0, true, 100.0, false, 60.0, false, 0, true, 0, 0, 0, false);
        ScoreResult onlyExperienceExcluded = new ScoreResult(100.0, false, 0, true, 60.0, false, 0, true, 0, 0, 0, false);

        assertThat(fit(onlySkillExcluded).limitedComparison()).isFalse();
        assertThat(fit(onlyExperienceExcluded).limitedComparison()).isFalse();
    }

    private List<EvaluationResponse> evaluateAll(Map<Long, EvaluationResult> results, List<Long> appliedIds) {
        List<JobPosting> postings = results.keySet().stream().map(this::jobPosting).toList();
        List<JobApplication> applications = postings.stream()
                .filter(posting -> appliedIds.contains(posting.getId()))
                .map(posting -> {
                    JobApplication application = mock(JobApplication.class);
                    when(application.getJobPosting()).thenReturn(posting);
                    when(application.getAppliedAt()).thenReturn(LocalDateTime.of(2026, 11, 2, 11, 40));
                    return application;
                })
                .toList();
        when(userProfileRepository.findById(PROFILE_ID)).thenReturn(Optional.of(mock(UserProfile.class)));
        when(evaluationWeightRepository.findByUserProfileId(PROFILE_ID)).thenReturn(Optional.of(mock(EvaluationWeight.class)));
        when(jobPostingRepository.findAll()).thenReturn(postings);
        when(jobApplicationRepository.findByUserProfileId(PROFILE_ID)).thenReturn(applications);
        for (JobPosting posting : postings) {
            EvaluationResult result = results.get(posting.getId());
            when(evaluationService.evaluate(any(), anyList(), anyList(), anyList(), any(), eq(posting), any())).thenReturn(result);
        }
        return evaluationQueryService.evaluateAll(PROFILE_ID);
    }

    private JobPosting jobPosting(Long id) {
        JobPosting jobPosting = mock(JobPosting.class);
        when(jobPosting.getId()).thenReturn(id);
        when(jobPosting.getCompanyName()).thenReturn("회사" + id);
        when(jobPosting.getTitle()).thenReturn("공고" + id);
        when(jobPosting.getOriginalUrl()).thenReturn("https://example.com/" + id);
        return jobPosting;
    }

    private EvaluationResult fitResult(Long jobPostingId) {
        return fitResult(jobPostingId, 100.0);
    }

    private EvaluationResult fitResult(Long jobPostingId, double totalScore) {
        return EvaluationResult.fit(jobPostingId, totalScore, scoreResult(false, true, true), List.of(),
                EvaluationReasoning.empty(), NO_SKILL_MATCH);
    }

    private EvaluationResult preferenceOnlyResult(Long jobPostingId, double totalScore) {
        return EvaluationResult.fit(jobPostingId, totalScore, scoreResult(true, false, true), List.of(),
                EvaluationReasoning.empty(), NO_SKILL_MATCH);
    }

    private EvaluationResult unfitResult(Long jobPostingId) {
        return EvaluationResult.unfit(jobPostingId, scoreResult(false, true, true), List.of("사유"), List.of(),
                EvaluationReasoning.empty(), false, NO_SKILL_MATCH);
    }

    private EvaluationResult insufficientResult(Long jobPostingId) {
        return EvaluationResult.insufficientInfo(jobPostingId, scoreResult(true, true, true), List.of(),
                EvaluationReasoning.empty(), NO_SKILL_MATCH);
    }

    private EvaluationResult fit(ScoreResult scoreResult) {
        return EvaluationResult.fit(1L, 60.0, scoreResult, List.of(), EvaluationReasoning.empty(), NO_SKILL_MATCH);
    }

    // 경험은 기술과 같은 조건으로 평가 제외된다.
    private static ScoreResult scoreResult(boolean skillExcluded, boolean preferenceExcluded, boolean certificateExcluded) {
        return new ScoreResult(
                skillExcluded ? 0 : 100.0, skillExcluded,
                skillExcluded ? 0 : 100.0, skillExcluded,
                preferenceExcluded ? 0 : 60.0, preferenceExcluded,
                certificateExcluded ? 0 : 60.0, certificateExcluded,
                0, 0, 0, false);
    }
}
