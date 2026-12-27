package com.jinwoo.jobfit.eval;

import com.jinwoo.jobfit.domain.evaluation.repository.JobRequirementExtractionRepository;
import com.jinwoo.jobfit.domain.evaluation.service.JobRequirementExtractor;
import com.jinwoo.jobfit.domain.evaluation.service.JobRequirementParser;
import com.jinwoo.jobfit.domain.evaluation.service.RequiredConditionChecker;
import com.jinwoo.jobfit.domain.evaluation.service.ScoreCalculator;
import com.jinwoo.jobfit.domain.evaluation.service.SkillAliasNormalizer;
import com.jinwoo.jobfit.domain.evaluation.vo.ConditionCheckResult;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;
import com.jinwoo.jobfit.domain.evaluation.vo.ScoreResult;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.repository.JobPostingRepository;
import com.jinwoo.jobfit.domain.user.entity.EvaluationWeight;
import com.jinwoo.jobfit.domain.user.entity.UserCertificate;
import com.jinwoo.jobfit.domain.user.entity.UserProfile;
import com.jinwoo.jobfit.domain.user.entity.UserProject;
import com.jinwoo.jobfit.domain.user.entity.UserSkill;
import com.jinwoo.jobfit.domain.user.repository.EvaluationWeightRepository;
import com.jinwoo.jobfit.domain.user.repository.UserCertificateRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProfileRepository;
import com.jinwoo.jobfit.domain.user.repository.UserProjectRepository;
import com.jinwoo.jobfit.domain.user.repository.UserSkillRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 저장된 추출 응답을 로컬 프로필로 판정·채점한다. LLM을 부르지 않는다. model-compare-judge 프로필에서만 뜬다.
 * - withoutDuplicates: 필수와 우대에 함께 남은 기술을 우대에서 뺀 결과.
 * - groundTruth: 같은 응답에서 기술 목록만 정답셋으로 바꾼 결과(참고용). 정답셋에는 경력·자격증·직무가 없어 응답 값을 그대로 둔다.
 * - flattened: 정답셋에는 택1 그룹이 없으므로, groundTruth와 점수를 비교할 수 있게 응답의 택1 그룹도 펼친 결과.
 *
 * 모든 공고의 마감이 지나 있어, 마감 전 시각으로 고정하고 실행한다:
 *   ./gradlew bootRun --args='--spring.profiles.active=model-compare-judge --server.port=0
 *     --jobfit.clock.fixed-instant=2026-08-01T00:00:00Z --compare.output=eval/model-comparison/raw/main'
 */
@Slf4j
@Component
@Profile("model-compare-judge")
@RequiredArgsConstructor
class ModelComparisonJudge {

    private final JobPostingRepository jobPostingRepository;
    private final JobRequirementExtractionRepository extractionRepository;
    private final JobRequirementParser jobRequirementParser;
    private final UserProfileRepository userProfileRepository;
    private final UserSkillRepository userSkillRepository;
    private final UserProjectRepository userProjectRepository;
    private final UserCertificateRepository userCertificateRepository;
    private final EvaluationWeightRepository evaluationWeightRepository;
    private final RequiredConditionChecker requiredConditionChecker;
    private final ScoreCalculator scoreCalculator;
    private final SkillAliasNormalizer skillAliasNormalizer;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper objectMapper;
    private final ApplicationContext context;

    @Value("${compare.output}")
    private String output;

    private record Judgement(String verdict, List<String> failedReasons, double totalScore, double preferenceScore) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void run() {
        int exitCode = 0;
        try {
            TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
            readOnly.setReadOnly(true);
            List<Map<String, Object>> rows = readOnly.execute(status -> judgeAll());
            Files.writeString(Path.of(output, "judge.json"),
                    objectMapper.writer(SerializationFeature.INDENT_OUTPUT).writeValueAsString(rows));
            log.info("[judge] 완료: {}건", rows.size());
        } catch (Exception e) {
            log.error("[judge] 실패", e);
            exitCode = 1;
        }
        int code = exitCode;
        System.exit(SpringApplication.exit(context, () -> code));
    }

    private List<Map<String, Object>> judgeAll() {
        JobRequirementExtractor extractor = new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> {
                    throw new IllegalStateException("판정 비교는 LLM을 호출하면 안 된다");
                }, jobRequirementParser, objectMapper, extractionRepository);
        List<UserProfile> profiles = userProfileRepository.findAll();
        if (profiles.size() != 1) {
            throw new IllegalStateException("프로필이 1개가 아님: " + profiles.size());
        }
        UserProfile profile = profiles.get(0);

        Map<Long, JsonNode> groundTruth = new HashMap<>();
        for (JsonNode g : read(Path.of("eval/ground_truth.json"))) {
            groundTruth.put(g.get("jobPostingId").asLong(), g);
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Path file : extractionFiles()) {
            JsonNode saved = read(file);
            if (!saved.get("outcome").asString().equals("SUCCESS")) {
                continue;
            }
            JobPosting posting = jobPostingRepository.findById(saved.get("jobPostingId").asLong()).orElseThrow();
            JobRequirementExtraction extraction = extractor.postProcess(posting, objectMapper.readValue(
                    saved.at("/response/choices/0/message/content").asString(), JobRequirementExtraction.class));

            Set<String> required = extraction.requiredSkillGroups().stream().flatMap(List::stream)
                    .map(skillAliasNormalizer::normalize).collect(Collectors.toSet());
            List<String> duplicated = extraction.preferredSkills().stream()
                    .filter(skill -> required.contains(skillAliasNormalizer.normalize(skill))).toList();
            List<String> preferredOnly = extraction.preferredSkills().stream()
                    .filter(skill -> !duplicated.contains(skill)).toList();

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("condition", saved.get("condition").asString());
            row.put("round", saved.get("round").asInt());
            row.put("jobPostingId", posting.getId());
            row.put("duplicated", duplicated);
            row.put("asIs", judge(profile, posting, extraction));
            row.put("withoutDuplicates", judge(profile, posting, withSkills(extraction,
                    extraction.requiredSkills(), extraction.requiredAnyOf(), preferredOnly)));
            row.put("flattened", judge(profile, posting, withSkills(extraction,
                    ExtractionEvalRunner.requiredForScoring(extraction), List.of(), extraction.preferredSkills())));
            JsonNode truth = groundTruth.get(posting.getId());
            row.put("groundTruth", judge(profile, posting, withSkills(extraction,
                    strings(truth.get("required")), List.of(), strings(truth.get("preferred")))));
            rows.add(row);
        }
        return rows;
    }

    private static JobRequirementExtraction withSkills(JobRequirementExtraction e, List<String> required,
                                                       List<List<String>> requiredAnyOf, List<String> preferred) {
        return new JobRequirementExtraction(required, requiredAnyOf, preferred, e.minYears(), e.maxYears(),
                e.newGraduateAllowed(), e.requiredCertificates(), e.preferredCertificates(), e.jobCategory());
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(v -> values.add(v.asString()));
        return values;
    }

    // EvaluationService.judge와 같은 순서: 지원 조건 → 점수 → 전부 평가 제외면 정보 부족 → 총점.
    private Judgement judge(UserProfile profile, JobPosting posting, JobRequirementExtraction extraction) {
        List<UserSkill> skills = userSkillRepository.findByUserProfileId(profile.getId());
        List<UserProject> projects = userProjectRepository.findByUserProfileId(profile.getId());
        List<UserCertificate> certificates = userCertificateRepository.findByUserProfileId(profile.getId());
        EvaluationWeight weight = evaluationWeightRepository.findByUserProfileId(profile.getId()).orElseThrow();

        ConditionCheckResult check = requiredConditionChecker.check(profile, posting, extraction);
        if (check.expired()) {
            throw new IllegalStateException("마감된 공고로 판정됨. jobfit.clock.fixed-instant를 마감 전으로 줄 것");
        }
        ScoreResult score = scoreCalculator.calculate(skills, projects, certificates, extraction);
        String verdict = !check.passed() ? "UNFIT" : score.allExcluded() ? "INSUFFICIENT_INFO" : "FIT";
        return new Judgement(verdict, check.failedReasons(),
                scoreCalculator.calculateTotalScore(score, weight), score.preferenceScore());
    }

    // 인프라 오류로 재실행한 건은 .a1과 .a2가 함께 있다. 성공한 것만 판정하므로 둘 다 읽어도 겹치지 않는다.
    private List<Path> extractionFiles() {
        try (Stream<Path> files = Files.walk(Path.of(output, "extraction"))) {
            return files.filter(f -> f.toString().endsWith(".json")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private JsonNode read(Path file) {
        try {
            return objectMapper.readTree(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
