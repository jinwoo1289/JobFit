package com.jinwoo.jobfit.eval;

import com.jinwoo.jobfit.domain.evaluation.repository.EvaluationReasoningCacheRepository;
import com.jinwoo.jobfit.domain.evaluation.repository.JobRequirementExtractionRepository;
import com.jinwoo.jobfit.domain.evaluation.service.EvaluationReasoningGenerator;
import com.jinwoo.jobfit.domain.evaluation.service.JobRequirementExtractor;
import com.jinwoo.jobfit.domain.evaluation.service.JobRequirementParser;
import com.jinwoo.jobfit.domain.evaluation.service.ScoreCalculator;
import com.jinwoo.jobfit.domain.evaluation.service.SkillAliasNormalizer;
import com.jinwoo.jobfit.domain.evaluation.service.SkillScoreCalculator;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.repository.JobPostingRepository;
import com.jinwoo.jobfit.domain.user.entity.UserCertificate;
import com.jinwoo.jobfit.domain.user.entity.UserProfile;
import com.jinwoo.jobfit.domain.user.entity.UserProject;
import com.jinwoo.jobfit.domain.user.entity.UserSkill;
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
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * 모델 교체 비교 러너. model-compare 프로필에서만 뜬다. 조건·합격 기준·실패 처리는 eval/model-comparison/README.md 참고.
 *
 * 실행 (레포 루트, max-calls를 넘기면 시작하지 않거나 멈춘다):
 *   ./gradlew bootRun --args='--spring.profiles.active=model-compare --server.port=0 --compare.mode=extraction --compare.max-calls=1 --compare.max-cost-usd=2.5
 *     --compare.conditions=luna-none --compare.ids=45 --compare.rounds=1 --compare.output=eval/model-comparison/raw/trial'
 *
 * - 프롬프트·스키마·후처리는 서비스 클래스를 그대로 쓰고 LLM 클라이언트만 바꾼다. 추출·근거 캐시와 llm_call_logs에 쓰지 않는다.
 * - 호출 1번 = 파일 1개. 이미 있는 파일은 다시 부르지 않으므로, 중간에 멈춘 측정은 같은 output으로 이어서 할 수 있다.
 */
@Slf4j
@Component
@Profile("model-compare")
@RequiredArgsConstructor
class ModelComparisonRunner {

    private static final Path RAW_ROOT = Path.of("eval/model-comparison/raw");
    private static final int MAX_CONSECUTIVE_INFRA_FAILURES = 3;

    private final JobPostingRepository jobPostingRepository;
    private final JobRequirementExtractionRepository extractionRepository;
    private final JobRequirementParser jobRequirementParser;
    private final UserProfileRepository userProfileRepository;
    private final UserSkillRepository userSkillRepository;
    private final UserProjectRepository userProjectRepository;
    private final UserCertificateRepository userCertificateRepository;
    private final ScoreCalculator scoreCalculator;
    private final SkillScoreCalculator skillScoreCalculator;
    private final SkillAliasNormalizer skillAliasNormalizer;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper objectMapper;
    private final ApplicationContext context;
    private final Clock clock;

    @Value("${OPENAI_API_KEY}")
    private String apiKey;
    @Value("${jobfit.llm.openai.connect-timeout}")
    private Duration connectTimeout;
    @Value("${jobfit.llm.openai.read-timeout}")
    private Duration readTimeout;

    @Value("${compare.mode}")
    private String mode;
    @Value("${compare.conditions:gpt-4o,luna-none,luna-low}")
    private String conditionLabels;
    // 비어 있으면 정답셋 전체.
    @Value("${compare.ids:}")
    private String ids;
    @Value("${compare.rounds:1}")
    private int rounds;
    @Value("${compare.max-calls}")
    private int maxCalls;
    // 누적 비용(달러)이 이 값에 닿으면 다음 호출을 하지 않고 멈춘다. 누적은 raw/ 아래에 이미 저장된 호출까지 합친다.
    @Value("${compare.max-cost-usd}")
    private double maxCostUsd;
    @Value("${compare.output}")
    private String output;

    private final Map<ModelComparisonCondition, ModelComparisonClient> clients = new EnumMap<>(ModelComparisonCondition.class);
    private int calls;
    private double totalCostUsd;
    private int consecutiveInfraFailures;

    private record Task(ModelComparisonCondition condition, int round, long jobPostingId) {
    }

    @EventListener(ApplicationReadyEvent.class)
    public void run() {
        int exitCode = 0;
        try {
            runAll();
        } catch (Exception e) {
            log.error("[compare] 중단: 호출 {}회", calls, e);
            exitCode = 1;
        }
        int code = exitCode;
        System.exit(SpringApplication.exit(context, () -> code));
    }

    private void runAll() throws IOException {
        if (!mode.equals("extraction") && !mode.equals("reasoning")) {
            throw new IllegalArgumentException("compare.mode는 extraction 또는 reasoning: " + mode);
        }
        List<Task> pending = new ArrayList<>();
        for (Task task : tasks()) {
            if (!Files.exists(file(task, 1))) {
                pending.add(task);
            }
        }
        if (pending.size() > maxCalls) {
            throw new IllegalStateException("예정 호출 " + pending.size() + "회가 max-calls " + maxCalls + "회를 넘음");
        }
        totalCostUsd = savedCostUsd();
        log.info("[compare] {} 예정 호출 {}회 (max-calls {}), 지금까지 비용 ${}", mode, pending.size(), maxCalls, totalCostUsd);
        for (Task task : pending) {
            execute(task, 1);
        }
        // 인프라 오류만 전체 실행이 끝난 뒤 1회 재실행한다. 바로 다시 부르면 같은 429를 또 받기 쉽다.
        for (Task task : tasks()) {
            if (outcomeOf(file(task, 1)).isInfra() && !Files.exists(file(task, 2))) {
                if (calls >= maxCalls) {
                    log.warn("[compare] max-calls에 도달해 재실행하지 않음: {}", task);
                    continue;
                }
                execute(task, 2);
            }
        }
        log.info("[compare] 완료: 호출 {}회, 누적 비용 ${}, 저장 위치 {}", calls, totalCostUsd, output);
    }

    // 시간대에 따른 응답 속도 차이가 한 조건에 몰리지 않도록, 공고·회차마다 조건 순서를 돌린다.
    private List<Task> tasks() throws IOException {
        List<ModelComparisonCondition> conditions = Arrays.stream(conditionLabels.split(","))
                .map(String::trim).map(ModelComparisonCondition::of).toList();
        List<Long> postingIds = postingIds();
        List<Task> tasks = new ArrayList<>();
        for (int round = 1; round <= rounds; round++) {
            for (int i = 0; i < postingIds.size(); i++) {
                for (int c = 0; c < conditions.size(); c++) {
                    tasks.add(new Task(conditions.get((c + i + round) % conditions.size()), round, postingIds.get(i)));
                }
            }
        }
        return tasks;
    }

    private List<Long> postingIds() throws IOException {
        if (!ids.isBlank()) {
            return Arrays.stream(ids.split(",")).map(String::trim).map(Long::valueOf).toList();
        }
        List<Long> all = new ArrayList<>();
        for (JsonNode g : objectMapper.readTree(Files.readString(Path.of("eval/ground_truth.json")))) {
            all.add(g.get("jobPostingId").asLong());
        }
        return all;
    }

    private double savedCostUsd() throws IOException {
        if (!Files.exists(RAW_ROOT)) {
            return 0;
        }
        double sum = 0;
        try (Stream<Path> files = Files.walk(RAW_ROOT)) {
            for (Path file : files.filter(f -> f.getFileName().toString().matches("\\d+\\.a\\d\\.json")).toList()) {
                JsonNode saved = objectMapper.readTree(Files.readString(file));
                sum += ModelComparisonCondition.of(saved.get("condition").asString()).costUsd(saved.at("/response/usage"));
            }
        }
        return sum;
    }

    private void execute(Task task, int attempt) throws IOException {
        if (totalCostUsd >= maxCostUsd) {
            throw new IllegalStateException("누적 비용 $" + totalCostUsd + "가 상한 $" + maxCostUsd + "에 도달");
        }
        JobPosting posting = jobPostingRepository.findById(task.jobPostingId())
                .orElseThrow(() -> new IllegalStateException("공고 없음: " + task.jobPostingId()));
        ModelComparisonClient client = clients.computeIfAbsent(task.condition(),
                c -> new ModelComparisonClient(c, objectMapper, apiKey, connectTimeout, readTimeout));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("mode", mode);
        result.put("condition", task.condition().label);
        result.put("round", task.round());
        result.put("jobPostingId", task.jobPostingId());
        result.put("attempt", attempt);
        result.put("runAt", OffsetDateTime.now(clock).toString());
        if (mode.equals("extraction")) {
            result.put("promptVersion", JobRequirementExtractor.EXTRACTION_PROMPT_VERSION);
        }
        result.put("parameters", task.condition().parameters());

        ModelComparisonClient.Call before = client.lastCall();
        Map<String, Object> parsed = new LinkedHashMap<>();
        RuntimeException failure = null;
        try {
            if (mode.equals("extraction")) {
                extract(posting, client, parsed);
            } else {
                generateReasoning(posting, client);
            }
        } catch (RuntimeException e) {
            failure = e;
        }
        ModelComparisonClient.Call call = client.lastCall();
        if (call == before) {
            throw new IllegalStateException("LLM을 호출하기 전에 실패: " + task, failure);
        }
        calls++;

        JsonNode response = readTreeOrNull(call.responseBody());
        result.put("outcome", call.outcome().name());
        result.put("httpStatus", call.httpStatus());
        result.put("durationMs", call.durationMs());
        result.put("responseModel", response == null ? null : response.path("model").asString(null));
        JsonNode usage = response == null ? objectMapper.createObjectNode() : response.path("usage");
        double costUsd = task.condition().costUsd(usage);
        totalCostUsd += costUsd;
        result.put("costUsd", costUsd);
        result.put("costWithoutCacheUsd", task.condition().costWithoutCacheUsd(usage));
        result.put("error", call.error());
        result.put("longestPostingOverlap", longestCommonSubstring(call.content(), posting.getDescription()));
        result.putAll(parsed);
        // JSON이 아닌 응답(5xx의 HTML 등)도 남도록 원문 문자열로 대신한다.
        result.put("response", response == null ? call.responseBody() : response);

        Path file = file(task, attempt);
        Files.createDirectories(file.getParent());
        Files.writeString(file, objectMapper.writer(SerializationFeature.INDENT_OUTPUT).writeValueAsString(result));
        log.info("[compare] {} {} r{} id={} a{} {} {}ms", calls, task.condition().label, task.round(), task.jobPostingId(),
                attempt, call.outcome(), call.durationMs());

        if (call.outcome() == ModelComparisonClient.Outcome.REQUEST_ERROR) {
            throw new IllegalStateException("요청 오류 HTTP " + call.httpStatus() + ": " + file);
        }
        if (call.outcome() == ModelComparisonClient.Outcome.SUCCESS && failure != null) {
            throw new IllegalStateException("응답은 정상인데 후처리에서 실패: " + file, failure);
        }
        consecutiveInfraFailures = call.outcome().isInfra() ? consecutiveInfraFailures + 1 : 0;
        if (consecutiveInfraFailures >= MAX_CONSECUTIVE_INFRA_FAILURES) {
            throw new IllegalStateException("인프라 오류 " + consecutiveInfraFailures + "번 연속: " + file);
        }
    }

    // 채점 형식은 ExtractionEvalRunner의 predictions와 같다.
    private void extract(JobPosting posting, ModelComparisonClient client, Map<String, Object> parsed) {
        JobRequirementExtractor extractor = new JobRequirementExtractor(
                client, jobRequirementParser, objectMapper, extractionRepository);
        JobRequirementExtraction raw = extractor.requestRawExtraction(posting);
        JobRequirementExtraction processed = extractor.postProcess(posting, raw);
        parsed.put("required", ExtractionEvalRunner.requiredForScoring(processed));
        parsed.put("preferred", processed.preferredSkills());
        parsed.put("requiredAnyOf", processed.requiredAnyOf());
        parsed.put("raw", Map.of(
                "required", ExtractionEvalRunner.requiredForScoring(raw),
                "preferred", raw.preferredSkills(),
                "requiredAnyOf", raw.requiredAnyOf()));
    }

    // 세 조건에 같은 추출 결과(기존 캐시)를 넣어 근거 생성만 비교한다. LLM 실패는 생성기가 삼키므로 client.lastCall()로 확인한다.
    private void generateReasoning(JobPosting posting, ModelComparisonClient client) {
        TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
        readOnly.setReadOnly(true);
        readOnly.executeWithoutResult(status -> {
            JobRequirementExtraction extraction = extractionRepository.findByJobPostingId(posting.getId())
                    .orElseThrow(() -> new IllegalStateException("추출 캐시 없음: " + posting.getId())).toExtraction();
            List<UserProfile> profiles = userProfileRepository.findAll();
            if (profiles.size() != 1) {
                throw new IllegalStateException("프로필이 1개가 아님: " + profiles.size());
            }
            UserProfile profile = profiles.get(0);
            List<UserSkill> skills = userSkillRepository.findByUserProfileId(profile.getId());
            List<UserProject> projects = userProjectRepository.findByUserProfileId(profile.getId());
            List<UserCertificate> certificates = userCertificateRepository.findByUserProfileId(profile.getId());
            new EvaluationReasoningGenerator(client, objectMapper, skillScoreCalculator, skillAliasNormalizer, emptyReasoningCache())
                    .generate(posting, extraction, profile, skills, projects, certificates,
                            scoreCalculator.calculate(skills, projects, certificates, extraction));
        });
    }

    // 항상 비어 있고 저장하지 않는 근거 캐시. 실제 캐시를 쓰면 기존 근거가 재사용되거나 덮어써진다.
    private static EvaluationReasoningCacheRepository emptyReasoningCache() {
        return (EvaluationReasoningCacheRepository) Proxy.newProxyInstance(
                ModelComparisonRunner.class.getClassLoader(),
                new Class<?>[]{EvaluationReasoningCacheRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findByJobPostingIdAndUserProfileId" -> Optional.empty();
                    case "save" -> args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private Path file(Task task, int attempt) {
        return Path.of(output, mode, task.condition().label, "r" + task.round(), task.jobPostingId() + ".a" + attempt + ".json");
    }

    private ModelComparisonClient.Outcome outcomeOf(Path file) throws IOException {
        return ModelComparisonClient.Outcome.valueOf(
                objectMapper.readTree(Files.readString(file)).get("outcome").asString());
    }

    private JsonNode readTreeOrNull(String body) {
        try {
            return body == null || body.isBlank() ? null : objectMapper.readTree(body);
        } catch (JacksonException e) {
            return null;
        }
    }

    // 응답에 공고 원문 문장이 그대로 들어갔는지 보려고, 공백을 하나로 줄인 뒤 가장 길게 겹치는 부분을 남긴다.
    static String longestCommonSubstring(String content, String description) {
        String a = content == null ? "" : content.replace("\\n", " ").replaceAll("\\s+", " ");
        String b = description == null ? "" : description.replaceAll("\\s+", " ");
        int[] previous = new int[b.length() + 1];
        int longest = 0;
        int end = 0;
        for (int i = 1; i <= a.length(); i++) {
            int[] current = new int[b.length() + 1];
            for (int j = 1; j <= b.length(); j++) {
                if (a.charAt(i - 1) == b.charAt(j - 1)) {
                    current[j] = previous[j - 1] + 1;
                    if (current[j] > longest) {
                        longest = current[j];
                        end = i;
                    }
                }
            }
            previous = current;
        }
        return a.substring(end - longest, end);
    }
}
