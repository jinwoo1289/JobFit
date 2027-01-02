package com.jinwoo.jobfit.eval;

import com.jinwoo.jobfit.domain.evaluation.client.OpenAiLlmClient;
import com.jinwoo.jobfit.domain.job.dto.JobPostingCreateRequest;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import com.jinwoo.jobfit.domain.job.service.JobPostingService;
import com.jinwoo.jobfit.domain.user.dto.EvaluationWeightRequest;
import com.jinwoo.jobfit.domain.user.dto.UserProfileCreateRequest;
import com.jinwoo.jobfit.domain.user.dto.UserProjectRequest;
import com.jinwoo.jobfit.domain.user.dto.UserSkillRequest;
import com.jinwoo.jobfit.domain.user.entity.CareerLevel;
import com.jinwoo.jobfit.domain.user.entity.EmploymentType;
import com.jinwoo.jobfit.domain.user.service.UserProfileService;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import com.zaxxer.hikari.metrics.IMetricsTracker;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 동시 평가에서 커넥션 풀 데드락(DB 행 잠금 데드락과 다름)이 생기는지 재는 측정 코드. 통과·실패를 가리는 테스트가 아니라서 JOBFIT_BENCH=true일 때만 돈다.
 * 비동기 전후를 같은 조건으로 비교하려고 남긴다. 실행 방법과 결과는 docs/journal/2027-01-02.md 참고.
 *
 * - LLM은 1.5초 늦게 응답하는 로컬 스텁 서버다. 키도 가짜라 실제 OpenAI는 부르지 않는다.
 * - DB는 일회용 컨테이너(localhost:15433/jobfit_bench)로 고정한다. 모든 표를 비우므로 개발용 DB(15432)에는 쓰지 않는다.
 * - Hikari 설정은 운영과 같은 기본값(최대 10개, 대기 30초)이다.
 */
@EnabledIfEnvironmentVariable(named = "JOBFIT_BENCH", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=" + ConcurrentEvaluationBenchmark.BENCH_DB_URL,
        "spring.datasource.username=bench",
        "spring.datasource.password=bench",
        "OPENAI_API_KEY=dummy-key-for-bench"
})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ConcurrentEvaluationBenchmark {

    static final String BENCH_DB_URL = "jdbc:postgresql://localhost:15433/jobfit_bench";
    private static final Path RESULT = Path.of("build/bench/concurrent-evaluation.md");
    private static final String BENCH_ID = "X-Bench-Id";

    private static final Duration LLM_DELAY = Duration.ofMillis(1500);
    // Hikari 대기 30초와 전체 평가 시간보다 충분히 길게 둬, 요청하는 쪽이 먼저 끊지 않게 한다.
    private static final Duration CLIENT_TIMEOUT = Duration.ofMinutes(10);
    private static final int POOL_SIZE = 10;
    private static final int FULL_EVALUATION_POSTINGS = 10;
    private static final int CACHED_ROUNDS = 5;

    private static final LlmStub LLM = new LlmStub();
    private static final PoolTracker TRACKER = new PoolTracker();
    private static final Map<String, String> FAILURE_CAUSES = new ConcurrentHashMap<>();
    private static final Map<String, Long> ARRIVED_AT = new ConcurrentHashMap<>();

    @TestBean
    private OpenAiLlmClient openAiLlmClient;
    @LocalServerPort
    private int port;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private UserProfileService userProfileService;
    @Autowired
    private JobPostingService jobPostingService;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private Long profileId;
    private List<Long> postingIds;

    static OpenAiLlmClient openAiLlmClient() {
        return new OpenAiLlmClient("dummy-key-for-bench", LLM.url(), Duration.ofSeconds(5), Duration.ofSeconds(30));
    }

    @TestConfiguration
    static class MeasurementConfig {

        @Bean
        static BeanPostProcessor poolTrackerInstaller() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessBeforeInitialization(Object bean, String beanName) {
                    if (bean instanceof HikariDataSource hikari) {
                        hikari.setMetricsTrackerFactory((poolName, stats) -> TRACKER);
                    }
                    return bean;
                }
            };
        }

        // 응답에는 500만 남으므로 실패 원인은 서버 안에서 잡아 요청 번호로 남긴다. 예외는 그대로 다시 던진다.
        @Bean
        FilterRegistrationBean<Filter> failureCauseFilter() {
            Filter filter = (request, response, chain) -> {
                String id = ((jakarta.servlet.http.HttpServletRequest) request).getHeader(BENCH_ID);
                if (id == null) {
                    chain.doFilter(request, response);
                    return;
                }
                ARRIVED_AT.putIfAbsent(id, System.nanoTime());
                try {
                    chain.doFilter(request, response);
                } catch (Exception e) {
                    FAILURE_CAUSES.put(id, classify(e));
                    throw e;
                }
            };
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter);
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }

    @BeforeAll
    static void startResult() throws IOException {
        Files.createDirectories(RESULT.getParent());
        Files.deleteIfExists(RESULT);
    }

    @AfterAll
    static void stopStub() {
        LLM.close();
    }

    @Test
    @Order(1)
    void oneRequest_connectionUsage() throws Exception {
        seed(FULL_EVALUATION_POSTINGS);
        line("## 1. 평가 요청 1개의 연결 점유");
        line("| 요청 | 응답 시간(초) | LLM 호출 | active 최대 | 연결 2개를 함께 잡은 비율 | 빌린 횟수 | 가장 긴 점유(초) | 나머지 점유 합(초) |");
        line("|---|---|---|---|---|---|---|---|");
        prepareCold();
        usageRow("단건, 캐시 없음", run(1, i -> evaluateOne(postingIds.get(0))));
        usageRow("단건, 캐시됨", run(1, i -> evaluateOne(postingIds.get(0))));
        prepareCold();
        usageRow("전체 10건, 캐시 없음", run(1, i -> evaluateAll()));
        usageRow("전체 10건, 모두 캐시됨", run(1, i -> evaluateAll()));
    }

    @Test
    @Order(2)
    void singleEvaluation_differentPostings_cold() throws Exception {
        seed(20);
        header("2-a. 단건 평가, 캐시 없음, 서로 다른 공고");
        for (int users : new int[]{1, 5, 9, 10, 20}) {
            int rounds = users >= 9 ? 3 : 1;
            for (int round = 1; round <= rounds; round++) {
                prepareCold();
                row(users, round, run(users, i -> evaluateOne(postingIds.get(i))));
            }
        }
    }

    @Test
    @Order(3)
    void fullEvaluation_cold() throws Exception {
        seed(FULL_EVALUATION_POSTINGS);
        header("2-b. 전체 평가(공고 10개), 캐시 없음");
        for (int users : new int[]{1, 5, 10, 20}) {
            prepareCold();
            row(users, 1, run(users, i -> evaluateAll()));
        }
    }

    @Test
    @Order(4)
    void fullEvaluation_cached() throws Exception {
        seed(FULL_EVALUATION_POSTINGS);
        header("2-c. 전체 평가(공고 10개), 모두 캐시됨");
        for (int users : new int[]{1, 5, 10, 20}) {
            prepareCold();
            fillCache();
            for (int round = 1; round <= CACHED_ROUNDS; round++) {
                row(users, round, run(users, i -> evaluateAll()));
            }
        }
    }

    @Test
    @Order(5)
    void postingList_duringColdFullEvaluation() throws Exception {
        seed(FULL_EVALUATION_POSTINGS);
        line("");
        line("## 3. 평가 중 공고 목록 조회 (한 명이 200ms 간격으로 계속 조회)");
        line("| 동시 평가 | 목록 조회 수 | 실패 | 평균(ms) | 중앙값(ms) | 최대(ms) | 실패 원인 | 평가 성공/실패 |");
        line("|---|---|---|---|---|---|---|---|");
        prepareCold();
        List<Call> idle = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            idle.add(send(list()));
            Thread.sleep(200);
        }
        probeRow("없음", idle, null);
        for (int users : new int[]{1, 5, 10, 20}) {
            prepareCold();
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                Future<Run> evaluation = executor.submit(() -> run(users, i -> evaluateAll()));
                List<Call> calls = new ArrayList<>();
                Thread.sleep(200);
                while (!evaluation.isDone()) {
                    calls.add(send(list()));
                    Thread.sleep(200);
                }
                probeRow(users + "명", calls, evaluation.get());
            }
        }
    }

    // ---- 준비 ----

    private void seed(int postings) throws Exception {
        assertBenchDatabase();
        awaitQuiet();
        jdbcTemplate.execute("TRUNCATE job_postings, user_profiles, job_requirement_extractions, "
                + "evaluation_reasoning_caches, llm_call_logs CASCADE");
        profileId = userProfileService.create(new UserProfileCreateRequest("백엔드 개발자", CareerLevel.NEW_GRADUATE, null, "서울",
                Set.of(EmploymentType.FULL_TIME), List.of(new UserSkillRequest("Java")),
                List.of(new UserProjectRequest("측정용 프로젝트", "측정용", List.of("Java"))), List.of(),
                new EvaluationWeightRequest(40, 30, 20, 10))).id();
        for (int i = 0; i < postings; i++) {
            jobPostingService.create(new JobPostingCreateRequest(JobSource.OTHER, "bench-" + i, "측정용 회사 " + i,
                    "백엔드 개발자 " + i, "https://example.com/bench/" + i, "서울", "신입", "학력무관", "Java",
                    """
                    [주요업무]
                    - 사내 서비스 서버 개발과 운영
                    [자격요건]
                    - Java, Spring Boot로 서버를 개발한 경험
                    - 관계형 DB 사용 경험
                    [우대사항]
                    - Docker 사용 경험이 있으면 좋음
                    """, CloseType.ALWAYS_OPEN, null));
        }
        postingIds = jdbcTemplate.queryForList("SELECT id FROM job_postings ORDER BY id", Long.class);
        assertThat(postingIds).hasSize(postings);
    }

    private void assertBenchDatabase() {
        String url = jdbcTemplate.execute((java.sql.Connection connection) -> connection.getMetaData().getURL());
        if (!BENCH_DB_URL.equals(url)) {
            throw new IllegalStateException("측정용 DB가 아니라 중단함: " + url);
        }
    }

    // 예열 요청 1번 → 캐시 비우기 → 풀이 쉬는 상태(연결 10개, 사용 0) 확인
    private void prepareCold() throws Exception {
        awaitQuiet();
        clearCaches();
        Call warmUp = send(evaluateOne(postingIds.get(0)));
        assertThat(warmUp.status()).as("예열 요청").isEqualTo(200);
        clearCaches();
        awaitQuiet();
    }

    private void clearCaches() {
        assertBenchDatabase();
        jdbcTemplate.execute("TRUNCATE job_requirement_extractions, evaluation_reasoning_caches, llm_call_logs");
    }

    // 캐시를 채우는 것은 측정이 아니므로 스텁 지연을 잠시 끈다.
    private void fillCache() throws Exception {
        LLM.delayMillis = 0;
        try {
            assertThat(send(evaluateAll()).status()).isEqualTo(200);
        } finally {
            LLM.delayMillis = LLM_DELAY.toMillis();
        }
        awaitQuiet();
    }

    private void awaitQuiet() throws Exception {
        long deadline = System.nanoTime() + Duration.ofMinutes(2).toNanos();
        while (pool().getActiveConnections() > 0 || pool().getThreadsAwaitingConnection() > 0
                || pool().getTotalConnections() != POOL_SIZE || LLM.inFlight.get() > 0) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("풀이 쉬는 상태로 돌아오지 않음");
            }
            Thread.sleep(50);
        }
    }

    private HikariPoolMXBean pool() throws Exception {
        return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean();
    }

    // ---- 측정 ----

    private record Call(int status, double millis, String cause, String id) {
        boolean failed() {
            return status != 200;
        }
    }

    private record Run(List<Call> calls, double wallMillis, double arrivalSpreadMillis, int maxActive, int maxPending,
                       double twoActiveRatio, int timeouts, List<Long> usageMillis, int llmCalls, long savedLogs) {
    }

    private Run run(int users, IntFunction<HttpRequest.Builder> request) throws Exception {
        TRACKER.reset();
        int llmBefore = LLM.calls.get();
        long logsBefore = countLogs();
        awaitQuiet();
        TRACKER.reset();

        List<int[]> samples = new ArrayList<>();
        AtomicReference<Exception> samplingFailure = new AtomicReference<>();
        Thread sampler = Thread.ofPlatform().daemon().start(() -> sample(samples, samplingFailure));
        List<Call> calls = new ArrayList<>();
        long startedAt;
        CyclicBarrier barrier = new CyclicBarrier(users + 1);
        try (ExecutorService executor = Executors.newFixedThreadPool(users)) {
            List<Future<Call>> futures = IntStream.range(0, users).mapToObj(i -> executor.submit(() -> {
                HttpRequest.Builder builder = request.apply(i);
                barrier.await();
                return send(builder);
            })).toList();
            startedAt = System.nanoTime();
            barrier.await();
            for (Future<Call> future : futures) {
                calls.add(future.get());
            }
        }
        double wallMillis = (System.nanoTime() - startedAt) / 1e6;
        sampler.interrupt();
        sampler.join();
        // 샘플링이 중간에 멈추면 active·pending 최대값이 실제보다 낮게 남으므로 측정을 실패로 끝낸다.
        if (samplingFailure.get() != null) {
            throw new IllegalStateException("연결 수 샘플링이 중간에 멈춤", samplingFailure.get());
        }
        awaitQuiet();
        List<Long> usage = List.copyOf(TRACKER.usageMillis);
        int timeouts = TRACKER.timeouts.get();

        List<Long> arrivals = calls.stream().map(call -> ARRIVED_AT.get(call.id())).filter(java.util.Objects::nonNull).sorted().toList();
        double spread = arrivals.isEmpty() ? 0 : (arrivals.get(arrivals.size() - 1) - arrivals.get(0)) / 1e6;
        return new Run(calls, wallMillis, spread,
                samples.stream().mapToInt(s -> s[0]).max().orElse(0),
                samples.stream().mapToInt(s -> s[1]).max().orElse(0),
                samples.stream().filter(s -> s[0] >= 2).count() / (double) Math.max(1, samples.size()),
                timeouts, usage, LLM.calls.get() - llmBefore, countLogs() - logsBefore);
    }

    private long countLogs() {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM llm_call_logs", Long.class);
        return count == null ? 0 : count;
    }

    private void sample(List<int[]> samples, AtomicReference<Exception> failure) {
        try {
            while (true) {
                samples.add(new int[]{pool().getActiveConnections(), pool().getThreadsAwaitingConnection()});
                Thread.sleep(50);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            failure.set(e);
        }
    }

    private Call send(HttpRequest.Builder builder) {
        String id = UUID.randomUUID().toString();
        HttpRequest request = builder.header(BENCH_ID, id).timeout(CLIENT_TIMEOUT).build();
        long startedAt = System.nanoTime();
        int status;
        String clientError = null;
        try {
            status = http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
        } catch (IOException e) {
            status = -1;
            clientError = "클라이언트 " + e.getClass().getSimpleName();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
        double millis = (System.nanoTime() - startedAt) / 1e6;
        String cause = status == 200 ? null
                : FAILURE_CAUSES.getOrDefault(id, clientError == null ? "HTTP " + status : clientError);
        return new Call(status, millis, cause, id);
    }

    private HttpRequest.Builder evaluateOne(Long postingId) {
        return HttpRequest.newBuilder(uri("/api/evaluations/" + profileId + "/jobs/" + postingId)).GET();
    }

    private HttpRequest.Builder evaluateAll() {
        return HttpRequest.newBuilder(uri("/api/evaluations")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"userProfileId\":" + profileId + "}"));
    }

    private HttpRequest.Builder list() {
        return HttpRequest.newBuilder(uri("/api/jobs")).GET();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private static String classify(Throwable e) {
        Throwable last = e;
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLTransientConnectionException) {
                return "연결 대기 시간 초과";
            }
            if (cause instanceof DataIntegrityViolationException) {
                return "캐시 저장 충돌";
            }
            last = cause;
        }
        return last.getClass().getSimpleName();
    }

    // ---- 출력 ----

    private void header(String title) {
        line("");
        line("## " + title);
        line("| 동시 | 회차 | 성공 | 실패 | 평균(초) | 최소(초) | 최대(초) | 성공만 평균(초) | active 최대 | pending 최대 | timeout | 도착 간격(ms) | LLM 호출 | 저장된 호출 기록 | 실패 원인 |");
        line("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|");
    }

    private void row(int users, int round, Run run) {
        List<Call> ok = run.calls().stream().filter(call -> !call.failed()).toList();
        line("| %d | %d | %d | %d | %.2f | %.2f | %.2f | %s | %d | %d | %d | %.0f | %d | %d | %s |".formatted(
                users, round, ok.size(), users - ok.size(), average(run.calls()) / 1000,
                run.calls().stream().mapToDouble(Call::millis).min().orElse(0) / 1000, max(run.calls()) / 1000,
                ok.isEmpty() ? "-" : String.format(Locale.ROOT, "%.2f", average(ok) / 1000),
                run.maxActive(), run.maxPending(), run.timeouts(), run.arrivalSpreadMillis(), run.llmCalls(), run.savedLogs(),
                causes(run.calls())));
    }

    private void usageRow(String name, Run run) {
        List<Long> usage = run.usageMillis().stream().sorted(Comparator.reverseOrder()).toList();
        line("| %s | %.3f | %d | %d | %.0f%% | %d | %.3f | %.3f |".formatted(name, average(run.calls()) / 1000, run.llmCalls(),
                run.maxActive(), run.twoActiveRatio() * 100, usage.size(), usage.get(0) / 1000.0,
                usage.stream().skip(1).mapToLong(Long::longValue).sum() / 1000.0));
    }

    private void probeRow(String name, List<Call> calls, Run evaluation) {
        List<Double> sorted = calls.stream().map(Call::millis).sorted().toList();
        long ok = evaluation == null ? 0 : evaluation.calls().stream().filter(call -> !call.failed()).count();
        line("| %s | %d | %d | %.0f | %.0f | %.0f | %s | %s |".formatted(name, calls.size(),
                calls.stream().filter(Call::failed).count(), average(calls), sorted.get(sorted.size() / 2), max(calls), causes(calls),
                evaluation == null ? "-" : ok + "/" + (evaluation.calls().size() - ok) + ", " + causes(evaluation.calls())));
    }

    private static double average(List<Call> calls) {
        return calls.stream().mapToDouble(Call::millis).average().orElse(0);
    }

    private static double max(List<Call> calls) {
        return calls.stream().mapToDouble(Call::millis).max().orElse(0);
    }

    private static String causes(List<Call> calls) {
        Map<String, Long> counts = calls.stream().filter(Call::failed)
                .collect(Collectors.groupingBy(Call::cause, TreeMap::new, Collectors.counting()));
        return counts.isEmpty() ? "-" : counts.entrySet().stream()
                .map(entry -> entry.getKey() + " " + entry.getValue()).collect(Collectors.joining(", "));
    }

    private static void line(String text) {
        try {
            Files.writeString(RESULT, text + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 풀이 알려 주는 연결 점유 시간과 대기 시간 초과 횟수를 모은다. */
    private static class PoolTracker implements IMetricsTracker {
        private final Queue<Long> usageMillis = new ConcurrentLinkedQueue<>();
        private final AtomicInteger timeouts = new AtomicInteger();

        @Override
        public void recordConnectionUsageMillis(long elapsedBorrowedMillis) {
            usageMillis.add(elapsedBorrowedMillis);
        }

        @Override
        public void recordConnectionTimeout() {
            timeouts.incrementAndGet();
        }

        private void reset() {
            usageMillis.clear();
            timeouts.set(0);
        }
    }

    /** OpenAI 대신 정해진 시간 뒤에 같은 답을 돌려준다. 추출과 근거 생성이 함께 쓸 수 있게 두 형식의 필드를 모두 담는다. */
    private static class LlmStub implements AutoCloseable {
        private static final String CONTENT = """
                {"requiredSkills":["Java","Spring Boot"],"requiredAnyOf":[],"preferredSkills":["Docker"],"minYears":null,"maxYears":null,
                "newGraduateAllowed":true,"requiredCertificates":[],"preferredCertificates":[],"jobCategory":"BACKEND_DEVELOPMENT",
                "matchedPoints":[],"gapPoints":[],"checkPoints":["측정용 확인 항목"]}""".replace("\n", "");

        private final HttpServer server;
        private final ExecutorService executor = Executors.newCachedThreadPool();
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicInteger inFlight = new AtomicInteger();
        private volatile long delayMillis = LLM_DELAY.toMillis();

        private LlmStub() {
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            byte[] body = ("{\"choices\":[{\"message\":{\"content\":\"" + CONTENT.replace("\"", "\\\"") + "\"}}],"
                    + "\"usage\":{\"prompt_tokens\":1000,\"completion_tokens\":100}}").getBytes(StandardCharsets.UTF_8);
            server.setExecutor(executor);
            server.createContext("/", exchange -> {
                calls.incrementAndGet();
                inFlight.incrementAndGet();
                try (exchange) {
                    exchange.getRequestBody().readAllBytes();
                    Thread.sleep(delayMillis);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    inFlight.decrementAndGet();
                }
            });
            server.start();
        }

        private String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions";
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }
}
