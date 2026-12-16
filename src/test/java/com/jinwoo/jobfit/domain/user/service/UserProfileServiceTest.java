package com.jinwoo.jobfit.domain.user.service;

import com.jinwoo.jobfit.domain.user.dto.EvaluationWeightRequest;
import com.jinwoo.jobfit.domain.user.dto.UserCertificateRequest;
import com.jinwoo.jobfit.domain.user.dto.UserProfileCreateRequest;
import com.jinwoo.jobfit.domain.user.dto.UserProfileResponse;
import com.jinwoo.jobfit.domain.user.dto.UserProjectRequest;
import com.jinwoo.jobfit.domain.user.dto.UserSkillRequest;
import com.jinwoo.jobfit.domain.user.entity.CareerLevel;
import com.jinwoo.jobfit.domain.user.entity.EmploymentType;
import com.jinwoo.jobfit.domain.job.dto.JobPostingCreateRequest;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import com.jinwoo.jobfit.domain.job.service.JobPostingService;
import com.jinwoo.jobfit.domain.user.repository.EvaluationWeightRepository;
import com.jinwoo.jobfit.domain.user.repository.JobApplicationRepository;
import com.jinwoo.jobfit.domain.user.repository.UserCertificateRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProfileRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProjectRepository;
import com.jinwoo.jobfit.domain.user.repository.UserSkillRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Set;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "jobfit.profile.edit-enabled=true")
@Transactional
class UserProfileServiceTest {

    @Autowired
    private UserProfileService userProfileService;
    @Autowired
    private UserProfileRepository userProfileRepository;
    @Autowired
    private UserSkillRepository userSkillRepository;
    @Autowired
    private UserProjectRepository userProjectRepository;
    @Autowired
    private UserCertificateRepository userCertificateRepository;
    @Autowired
    private EvaluationWeightRepository evaluationWeightRepository;
    @Autowired
    private JobApplicationService jobApplicationService;
    @Autowired
    private JobApplicationRepository jobApplicationRepository;
    @Autowired
    private JobPostingService jobPostingService;
    @Autowired
    private EntityManager entityManager;

    @Test
    void delete_removesProfileAndAllAssociatedData() {
        UserProfileResponse created = userProfileService.create(newCreateRequest());
        Long id = created.id();
        entityManager.flush();
        entityManager.clear();

        assertThat(userSkillRepository.findByUserProfileId(id)).isNotEmpty();
        assertThat(userProjectRepository.findByUserProfileId(id)).isNotEmpty();
        assertThat(userCertificateRepository.findByUserProfileId(id)).isNotEmpty();
        assertThat(evaluationWeightRepository.findByUserProfileId(id)).isPresent();

        // 지원 완료 기록이 있어도 FK 위반 없이 함께 삭제되어야 한다.
        // 시드 데이터에 의존하지 않도록 테스트 전용 공고를 만든다. 클래스의 @Transactional로 테스트 후 롤백되어 정리된다.
        Long jobPostingId = jobPostingService.create(newJobPostingRequest("test-profile-delete-" + UUID.randomUUID())).id();
        jobApplicationService.markApplied(id, jobPostingId);
        entityManager.flush();
        entityManager.clear();
        assertThat(jobApplicationRepository.findByUserProfileId(id)).hasSize(1);

        userProfileService.delete(id);
        entityManager.flush();
        entityManager.clear();

        assertThat(userProfileRepository.findById(id)).isEmpty();
        assertThat(userSkillRepository.findByUserProfileId(id)).isEmpty();
        assertThat(userProjectRepository.findByUserProfileId(id)).isEmpty();
        assertThat(userCertificateRepository.findByUserProfileId(id)).isEmpty();
        assertThat(evaluationWeightRepository.findByUserProfileId(id)).isEmpty();
        assertThat(jobApplicationRepository.findByUserProfileId(id)).isEmpty();
    }

    private UserProfileCreateRequest newCreateRequest() {
        return new UserProfileCreateRequest(
                "백엔드 개발자",
                CareerLevel.NEW_GRADUATE,
                null,
                "서울",
                Set.of(EmploymentType.FULL_TIME),
                List.of(new UserSkillRequest("Java")),
                List.of(new UserProjectRequest("JobFit", "채용 적합도 서비스", List.of("spring", "jpa"))),
                List.of(new UserCertificateRequest("OPIc", "IH", LocalDate.of(2024, 3, 15))),
                new EvaluationWeightRequest(40, 30, 20, 10)
        );
    }

    private JobPostingCreateRequest newJobPostingRequest(String externalId) {
        return new JobPostingCreateRequest(
                JobSource.SARAMIN,
                externalId,
                "테스트회사",
                "프로필 삭제 테스트 공고",
                "https://example.com/" + externalId,
                "서울",
                "신입",
                "학력무관",
                "Java",
                "Java 백엔드 개발자를 모집합니다.",
                CloseType.ALWAYS_OPEN,
                null
        );
    }
}
