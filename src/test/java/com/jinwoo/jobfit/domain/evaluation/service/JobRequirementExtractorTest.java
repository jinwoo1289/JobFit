package com.jinwoo.jobfit.domain.evaluation.service;

import com.jinwoo.jobfit.domain.evaluation.client.JsonSchemaFormat;
import com.jinwoo.jobfit.domain.evaluation.client.LlmClient;
import com.jinwoo.jobfit.domain.evaluation.entity.JobRequirementExtractionEntity;
import com.jinwoo.jobfit.domain.evaluation.exception.LlmResponseException;
import com.jinwoo.jobfit.domain.evaluation.repository.JobRequirementExtractionRepository;
import com.jinwoo.jobfit.domain.evaluation.vo.JobCategory;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementExtraction;
import com.jinwoo.jobfit.domain.evaluation.vo.JobRequirementReExtraction;
import com.jinwoo.jobfit.domain.job.entity.CloseType;
import com.jinwoo.jobfit.domain.job.entity.JobPosting;
import com.jinwoo.jobfit.domain.job.entity.JobSource;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.RecordComponent;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * JobRequirementExtractor의 개념어 후처리 필터를 LLM 호출 없이(FakeLlmClient 역할의 람다) 검증한다.
 * 파수에이아이(55234023), 원테크스탑(55205788) 공고의 기술 나열 방식을 본떠 만든 합성 픽스처를 쓴다(원문은 레포에 두지 않음).
 */
class JobRequirementExtractorTest {

    private final JobRequirementParser jobRequirementParser = new JobRequirementParser();
    private final ObjectMapper objectMapper = new ObjectMapper();

    // 파수에이아이(55234023)의 기술 섹션처럼 Java·React.js 같은 구체적 기술명과 동시성 프로그래밍·데이터 시각화 같은
    // 개념어가 한 섹션에 섞여 있을 때, 개념어만 제거되어야 한다.
    @Test
    void extract_pasuAiPosting_removesConceptSkillsFromRequiredSkills() {
        JobPosting jobPosting = pasuAiJobPosting();
        String llmResponse = """
                {"requiredSkills": ["Java","Spring Framework","RDBMS/SQL","React.js","Redux","TypeScript","HTTP","웹 보안","비동기 프로그래밍","데이터 시각화","동시성 프로그래밍","네트워크 통신 프로그래밍"], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse);

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.requiredSkills()).containsExactly(
                "Java", "Spring Framework", "RDBMS/SQL", "React.js", "Redux", "TypeScript"
        );
    }

    @Test
    void extract_pasuAiPosting_removesConceptSkillsFromPreferredSkillsToo() {
        JobPosting jobPosting = pasuAiJobPosting();
        String llmResponse = """
                {"requiredSkills": ["Java"], "preferredSkills": ["동시성 프로그래밍","데이터 시각화","Redux"], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse);

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.preferredSkills()).containsExactly("Redux");
    }

    // 파수에이아이(55234023)처럼 웹 보안 항목 괄호 안에 SSL·XSS·CORS 같은 보안 개념이 적혀 있어, HTTP와 함께 기술로 뽑히는 경우.
    // LLM이 표기를 바꿔 내보내도 걸러지도록 대소문자와 무관하게 제거되어야 한다.
    @Test
    void extract_pasuAiPosting_removesWebProtocolAndSecurityConceptsIgnoringCase() {
        JobPosting jobPosting = pasuAiJobPosting();
        String llmResponse = """
                {"requiredSkills": ["Java","HTTP","SSL","XSS","CORS","React.js"], "preferredSkills": ["Http","ssl","Xss","cors","Redux"], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "FULLSTACK_DEVELOPMENT"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse);

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.requiredSkills()).containsExactly("Java", "React.js");
        assertThat(extraction.preferredSkills()).containsExactly("Redux");
    }

    // 블록리스트는 정확히 일치하는 경우만 제거하므로, 보안 개념명이 포함된 구체적인 기술명은 남겨야 한다.
    @Test
    void extract_keepsSkillsThatOnlyContainBlockedTerms() {
        JobPosting jobPosting = pasuAiJobPosting();
        String llmResponse = """
                {"requiredSkills": ["HTTP/2","OpenSSL","Spring Security"], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse);

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.requiredSkills()).containsExactly("HTTP/2", "OpenSSL", "Spring Security");
    }

    // 원테크스탑(55205788)은 자격요건에 기술 조건이 없고 우대사항에만 기술 스택이 나열된 경우로(그래서 스텁도 requiredSkills는 비어 있다),
    // 필터가 멀쩡한 기술명을 지우지 않는지 확인한다.
    // 함께 나열된 CI/CD는 방법론이라 프롬프트 금지어인데도 다시 추출된 적이 있어 후처리로 제거되어야 한다.
    @Test
    void extract_wonTechStopPosting_keepsAllSkillsExceptCiCd() {
        JobPosting jobPosting = wonTechStopJobPosting();
        String llmResponse = """
                {"requiredSkills": [], "preferredSkills": ["Java","Python","Node.js","NestJS","Next.js","React","JSP","PostgreSQL","Oracle","GCP","Git","CI/CD"], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "FULLSTACK_DEVELOPMENT"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse);

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.requiredSkills()).isEmpty();
        assertThat(extraction.preferredSkills()).containsExactly(
                "Java", "Python", "Node.js", "NestJS", "Next.js", "React", "JSP", "PostgreSQL", "Oracle", "GCP", "Git"
        );
    }

    // CI/CD는 표기만 다르게 나와도(소문자 등) required/preferred 양쪽에서 제거되어야 한다.
    @Test
    void extract_removesCiCdIgnoringCaseFromBothSkillLists() {
        String llmResponse = """
                {"requiredSkills": ["Java","ci/cd"], "preferredSkills": ["CI/CD","Docker"], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse);

        JobRequirementExtraction extraction = extractor.extract(pasuAiJobPosting());

        assertThat(extraction.requiredSkills()).containsExactly("Java");
        assertThat(extraction.preferredSkills()).containsExactly("Docker");
    }

    // 링크알파코리아(54428738)의 등록 키워드에는 Python·TypeScript·MCP 같은 기술명과 LLM·AI Agent 같은 분야명·개념어가 섞여 있다.
    // 분야명 "LLM"/"AI"뿐 아니라 "AI Agent"처럼 복합어여도 개념어 목록에 있으면 제거하고, MCP 같은 구체적인 기술명은 남긴다.
    // 블록리스트는 여전히 정확히 일치할 때만 제거하므로, 목록에 없는 복합어는 보존된다.
    // (평가 라벨링 규칙과 같은 기준을 쓰도록 "AI Agent"를 개념어 목록에 추가했다.)
    @Test
    void extract_linkAlphaPosting_removesCompoundTermsInConceptList() {
        JobPosting jobPosting = linkAlphaJobPosting();
        String llmResponse = """
                {"requiredSkills": ["Python","TypeScript","LLM","AI","AI Agent","생성형 AI","MCP","PostgreSQL","AWS"], "preferredSkills": [], "minYears": 5, "maxYears": null, "newGraduateAllowed": false, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "AI_ML"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse);

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.requiredSkills()).containsExactly(
                "Python", "TypeScript", "MCP", "PostgreSQL", "AWS"
        );
    }

    // v0 평가에서 필터를 통과한 오탐 개념어(REST API, NoSQL, Cloud 등)는 대소문자와 무관하게 required/preferred/택1 그룹
    // 모두에서 제거되어야 한다. "Spring Cloud", "FastAPI"처럼 개념어를 포함한 구체적 기술명과, 블록리스트에 넣지 않은 MSA는 남는다.
    @Test
    void extract_removesV0FalsePositiveConceptSkillsIgnoringCase() {
        String llmResponse = """
                {"requiredSkills": ["Java","rest api","RESTful API","Api","Spring Cloud","MSA"], "requiredAnyOf": [["MySQL","nosql"],["Cloud","AWS","GCP"]], "preferredSkills": ["FastAPI","NOSQL","CLOUD","Cache DB","graph db","Machine Learning","backend development","Fullstack Development","LLM API","Redis"], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse);

        JobRequirementExtraction extraction = extractor.extract(pasuAiJobPosting());

        assertThat(extraction.requiredSkills()).containsExactly("Java", "Spring Cloud", "MSA", "MySQL");
        assertThat(extraction.requiredAnyOf()).containsExactly(List.of("AWS", "GCP"));
        assertThat(extraction.preferredSkills()).containsExactly("FastAPI", "Redis");
    }

    // 블록리스트가 확장되기 전에 캐시된 결과(예: "AI", "웹 보안" 등 개념어가 그대로 저장된 데이터)도
    // 조회 시점에 동일한 필터를 통과해야 한다.
    @Test
    void extract_cachedEntryContainsConceptSkills_filtersOnReadAndNeverCallsLlm() {
        JobPosting jobPosting = pasuAiJobPosting();
        JobRequirementExtractionEntity cachedEntity = new JobRequirementExtractionEntity(jobPosting, new JobRequirementExtraction(
                List.of("Java", "웹 보안", "동시성 프로그래밍", "AI"),
                List.of("LLM", "React", "생성형 AI"),
                null, null, true,
                List.of(),
                List.of(),
                JobCategory.BACKEND_DEVELOPMENT
        ), JobRequirementExtractor.EXTRACTION_PROMPT_VERSION);
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(cachedEntity));
        JobRequirementExtractor extractor = new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> {
                    throw new IllegalStateException("캐시 적중 시 LLM을 호출하면 안 된다");
                },
                jobRequirementParser,
                objectMapper,
                repository
        );

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.requiredSkills()).containsExactly("Java");
        assertThat(extraction.preferredSkills()).containsExactly("React");
    }

    // 기술이 빈 결과도 캐시해야 평가마다 LLM을 다시 부르지 않는다. (국민은행 IT·토스페이먼츠 SRE·한국투자증권 공고)
    @Test
    void extract_noSkillsForDevelopmentJob_cachesResult() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = extractorWith(emptySkillsResponse("\"BACKEND_DEVELOPMENT\""), repository);

        JobRequirementExtraction extraction = extractor.extract(pasuAiJobPosting());

        assertThat(extraction.requiredSkills()).isEmpty();
        assertThat(extraction.jobCategory()).isEqualTo(JobCategory.BACKEND_DEVELOPMENT);
        Mockito.verify(repository).save(Mockito.any(JobRequirementExtractionEntity.class));
    }

    // null은 판단 근거 부족을 뜻하는 정상 응답이므로 캐시한다.
    @Test
    void extract_nullJobCategory_cachesResult() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = extractorWith(emptySkillsResponse("null"), repository);

        JobRequirementExtraction extraction = extractor.extract(pasuAiJobPosting());

        assertThat(extraction.jobCategory()).isNull();
        Mockito.verify(repository).save(Mockito.any(JobRequirementExtractionEntity.class));
    }

    // 한국언론진흥재단(55219318)처럼 제목·본문에 IT 키워드가 있는 공고가 OTHER로 나오면 null로 낮춰 저장한다.
    @Test
    void extract_otherWithItKeyword_savesNullJobCategory() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = extractorWith(emptySkillsResponse("\"OTHER\""), repository);

        JobRequirementExtraction extraction = extractor.extract(kpfJobPosting());

        assertThat(extraction.jobCategory()).isNull();
        assertThat(savedEntity(repository).getJobCategory()).isNull();
    }

    // IT 키워드가 없더라도 기술이 추출됐다면 비IT 직무라는 OTHER와 모순되므로 null로 낮춘다.
    @Test
    void extract_otherWithSkills_savesNullJobCategory() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        String llmResponse = """
                {"requiredSkills": ["SQL"], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "OTHER"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse, repository);

        JobRequirementExtraction extraction = extractor.extract(shillaStayJobPosting());

        assertThat(extraction.jobCategory()).isNull();
        assertThat(savedEntity(repository).getJobCategory()).isNull();
    }

    // 신라스테이 호텔 공고처럼 IT 키워드도 기술도 없는 순수 비IT 공고는 OTHER를 그대로 둔다.
    @Test
    void extract_otherForNonItPosting_keepsOther() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = extractorWith(emptySkillsResponse("\"OTHER\""), repository);

        JobRequirementExtraction extraction = extractor.extract(shillaStayJobPosting());

        assertThat(extraction.jobCategory()).isEqualTo(JobCategory.OTHER);
        assertThat(savedEntity(repository).getJobCategory()).isEqualTo(JobCategory.OTHER);
    }

    // 프롬프트 버전이 다른 캐시는 무시하고 재추출하며, 유니크 제약 충돌 없이 같은 행을 덮어쓴다.
    @Test
    void extract_cachedWithOldPromptVersion_reextractsAndOverwritesSameRow() {
        JobPosting jobPosting = pasuAiJobPosting();
        JobRequirementExtractionEntity staleEntity = new JobRequirementExtractionEntity(jobPosting,
                new JobRequirementExtraction(List.of(), List.of(), null, null, true, List.of(), List.of(), JobCategory.OTHER),
                JobRequirementExtractor.EXTRACTION_PROMPT_VERSION - 1);
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(staleEntity));
        String llmResponse = """
                {"requiredSkills": ["Java"], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": ["정보처리기사"], "jobCategory": "BACKEND_DEVELOPMENT"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse, repository);

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.jobCategory()).isEqualTo(JobCategory.BACKEND_DEVELOPMENT);
        Mockito.verify(repository).save(Mockito.same(staleEntity));
        assertThat(staleEntity.getJobCategory()).isEqualTo(JobCategory.BACKEND_DEVELOPMENT);
        assertThat(staleEntity.getRequiredSkills()).isEqualTo("Java");
        assertThat(staleEntity.getPreferredCertificates()).isEqualTo("정보처리기사");
        assertThat(staleEntity.isExtractedWith(JobRequirementExtractor.EXTRACTION_PROMPT_VERSION)).isTrue();
    }

    // prompt_version 컬럼 추가 이전에 저장된 행(null)도 버전 불일치로 보고 재추출한다.
    @Test
    void extract_cachedWithoutPromptVersion_reextracts() {
        JobPosting jobPosting = pasuAiJobPosting();
        JobRequirementExtractionEntity legacyEntity = new JobRequirementExtractionEntity(jobPosting,
                new JobRequirementExtraction(List.of(), List.of(), null, null, true, List.of(), List.of(), JobCategory.OTHER),
                JobRequirementExtractor.EXTRACTION_PROMPT_VERSION);
        ReflectionTestUtils.setField(legacyEntity, "promptVersion", null);
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(legacyEntity));
        JobRequirementExtractor extractor = extractorWith(emptySkillsResponse("\"BACKEND_DEVELOPMENT\""), repository);

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.jobCategory()).isEqualTo(JobCategory.BACKEND_DEVELOPMENT);
        Mockito.verify(repository).save(Mockito.same(legacyEntity));
    }

    // LLM 장애 중에는 옛 버전 캐시가 정규식 fallback보다 정확하므로, 덮어쓰지 않고 그대로 사용한다.
    @Test
    void extract_cachedWithOldPromptVersionAndLlmFails_usesOldCacheWithoutOverwriting() {
        JobPosting jobPosting = pasuAiJobPosting();
        int oldVersion = JobRequirementExtractor.EXTRACTION_PROMPT_VERSION - 1;
        JobRequirementExtractionEntity staleEntity = new JobRequirementExtractionEntity(jobPosting,
                new JobRequirementExtraction(List.of("Java"), List.of(), null, null, true, List.of(), List.of("정보처리기사"),
                        JobCategory.BACKEND_DEVELOPMENT),
                oldVersion);
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(staleEntity));
        JobRequirementExtractor extractor = failingExtractor(repository, new AtomicInteger());

        JobRequirementExtraction extraction = extractor.extract(jobPosting);

        assertThat(extraction.requiredSkills()).containsExactly("Java");
        assertThat(extraction.preferredCertificates()).containsExactly("정보처리기사");
        assertThat(extraction.jobCategory()).isEqualTo(JobCategory.BACKEND_DEVELOPMENT);
        Mockito.verify(repository, Mockito.never()).save(Mockito.any());
        assertThat(staleEntity.isExtractedWith(oldVersion)).isTrue();
    }

    @Test
    void extract_noCacheAndLlmFails_returnsFallbackWithoutSaving() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = failingExtractor(repository, new AtomicInteger());

        JobRequirementExtraction extraction = extractor.extract(pasuAiJobPosting());

        assertThat(extraction.requiredSkills()).isEmpty();
        assertThat(extraction.preferredSkills()).isEmpty();
        assertThat(extraction.jobCategory()).isNull();
        Mockito.verify(repository, Mockito.never()).save(Mockito.any());
    }

    // 같은 요청에서 연속으로 실패하면(예: 429 insufficient_quota) 남은 공고는 LLM을 호출하지 않고 실패 경로로 보낸다.
    @Test
    void extract_consecutiveFailuresInSameRequest_skipsLlmForRemainingPostings() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        AtomicInteger llmCalls = new AtomicInteger();
        JobRequirementExtractor extractor = failingExtractor(repository, llmCalls);
        LlmCallBreaker breaker = new LlmCallBreaker();

        for (int i = 0; i < 5; i++) {
            JobRequirementExtraction extraction = extractor.extract(pasuAiJobPosting(), breaker);
            assertThat(extraction.jobCategory()).isNull();
        }

        assertThat(llmCalls.get()).isEqualTo(LlmCallBreaker.CONSECUTIVE_FAILURE_THRESHOLD);
        Mockito.verify(repository, Mockito.never()).save(Mockito.any());
    }

    // 실패 횟수는 연속일 때만 누적된다. 중간에 성공하면 다시 0부터 센다.
    @Test
    void extract_failureThenSuccess_resetsConsecutiveFailures() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        AtomicInteger llmCalls = new AtomicInteger();
        JobRequirementExtractor extractor = new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> {
                    // 1, 3번째 호출만 실패시켜 연속 실패가 임계값에 닿지 않게 한다.
                    if (llmCalls.incrementAndGet() % 2 == 1) {
                        throw new IllegalStateException("일시적 장애");
                    }
                    return emptySkillsResponse("\"BACKEND_DEVELOPMENT\"");
                },
                jobRequirementParser,
                objectMapper,
                repository
        );
        LlmCallBreaker breaker = new LlmCallBreaker();

        for (int i = 0; i < 4; i++) {
            extractor.extract(pasuAiJobPosting(), breaker);
        }

        assertThat(llmCalls.get()).isEqualTo(4);
        assertThat(breaker.isOpen()).isFalse();
    }

    // 강제 재추출은 현재 버전으로 캐시돼 있어도 LLM을 다시 호출하고 같은 행을 덮어쓰며, 변경 전/후를 함께 돌려준다.
    @Test
    void reExtract_cachedWithCurrentPromptVersion_callsLlmAndOverwritesSameRow() {
        JobPosting jobPosting = pasuAiJobPosting();
        JobRequirementExtractionEntity cachedEntity = new JobRequirementExtractionEntity(jobPosting,
                new JobRequirementExtraction(List.of(), List.of("Java"), null, null, true, List.of(), List.of(), JobCategory.BACKEND_DEVELOPMENT),
                JobRequirementExtractor.EXTRACTION_PROMPT_VERSION);
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(cachedEntity));
        AtomicInteger llmCalls = new AtomicInteger();
        JobRequirementExtractor extractor = new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> {
                    llmCalls.incrementAndGet();
                    return """
                            {"requiredSkills": ["AWS"], "preferredSkills": ["Java"], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
                            """;
                },
                jobRequirementParser,
                objectMapper,
                repository
        );

        JobRequirementReExtraction result = extractor.reExtract(jobPosting);

        assertThat(llmCalls.get()).isEqualTo(1);
        assertThat(result.before().requiredSkills()).isEmpty();
        assertThat(result.after().requiredSkills()).containsExactly("AWS");
        Mockito.verify(repository).save(Mockito.same(cachedEntity));
        assertThat(cachedEntity.getRequiredSkills()).isEqualTo("AWS");
    }

    @Test
    void reExtract_noCache_returnsNullBeforeAndSavesNewRow() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = extractorWith(emptySkillsResponse("\"BACKEND_DEVELOPMENT\""), repository);

        JobRequirementReExtraction result = extractor.reExtract(pasuAiJobPosting());

        assertThat(result.before()).isNull();
        assertThat(result.after().jobCategory()).isEqualTo(JobCategory.BACKEND_DEVELOPMENT);
        Mockito.verify(repository).save(Mockito.any(JobRequirementExtractionEntity.class));
    }

    // 재추출은 fallback으로 대체하지 않고 실패를 드러내며, 기존 캐시를 건드리지 않는다.
    @Test
    void reExtract_llmFails_throwsWithoutTouchingCache() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> {
                    throw new IllegalStateException("OpenAI 장애");
                },
                jobRequirementParser,
                objectMapper,
                repository
        );

        assertThatThrownBy(() -> extractor.reExtract(pasuAiJobPosting()))
                .isInstanceOf(LlmResponseException.class);
        Mockito.verify(repository, Mockito.never()).save(Mockito.any());
    }

    // LlmResponseException 계열이 아닌 예외는 LlmResponseException으로 감싸되, 원인 추적을 위해 cause를 유지한다.
    @Test
    void reExtract_nonLlmResponseException_wrapsAndKeepsCause() {
        IllegalStateException original = new IllegalStateException("OpenAI 장애");
        JobRequirementExtractor extractor = new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> {
                    throw original;
                },
                jobRequirementParser,
                objectMapper,
                neverCachedExtractionRepository()
        );

        assertThatThrownBy(() -> extractor.reExtract(pasuAiJobPosting()))
                .isExactlyInstanceOf(LlmResponseException.class)
                .hasCause(original);
    }

    // 택1 그룹 안의 기술에도 개념어 필터를 적용한다. 필터 후 하나만 남은 그룹은 단일 필수 기술로 옮기고,
    // 그룹에 들어간 기술이 requiredSkills에도 중복으로 있으면 requiredSkills에서 뺀다. (브레인즈컴퍼니 55330482)
    @Test
    void extract_requiredAnyOf_appliesConceptFilterAndRemovesDuplicatesFromRequiredSkills() {
        String llmResponse = """
                {"requiredSkills": ["Java", "Windows", "Git"], "requiredAnyOf": [["Linux", "Windows"], ["HTTP", "gRPC"], ["AI", "LLM"]], "preferredSkills": [], "minYears": null, "maxYears": 2, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "BACKEND_DEVELOPMENT"}
                """;
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = extractorWith(llmResponse, repository);

        JobRequirementExtraction extraction = extractor.extract(pasuAiJobPosting());

        assertThat(extraction.requiredSkills()).containsExactly("Java", "Git", "gRPC");
        assertThat(extraction.requiredAnyOf()).containsExactly(List.of("Linux", "Windows"));
        JobRequirementExtractionEntity saved = savedEntity(repository);
        assertThat(saved.getRequiredAnyOf()).isEqualTo("Linux|Windows");
        assertThat(saved.toExtraction().requiredAnyOf()).containsExactly(List.of("Linux", "Windows"));
    }

    // requiredAnyOf 컬럼 추가 이전에 저장된 행(null)은 그룹이 없는 것으로 읽는다.
    @Test
    void entity_withoutRequiredAnyOfColumnValue_readsAsEmptyGroups() {
        JobRequirementExtractionEntity legacyEntity = new JobRequirementExtractionEntity(pasuAiJobPosting(),
                new JobRequirementExtraction(List.of("Java"), List.of(), null, null, true, List.of(), List.of(), JobCategory.BACKEND_DEVELOPMENT),
                5);
        ReflectionTestUtils.setField(legacyEntity, "requiredAnyOf", null);

        assertThat(legacyEntity.toExtraction().requiredAnyOf()).isEmpty();
        assertThat(legacyEntity.toExtraction().requiredSkills()).containsExactly("Java");
    }

    // 택1 그룹만 추출된 IT 공고가 OTHER로 나와도, 기술이 있는 것으로 보고 null로 낮춘다.
    @Test
    void extract_otherWithOnlyRequiredAnyOf_savesNullJobCategory() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        String llmResponse = """
                {"requiredSkills": [], "requiredAnyOf": [["Python", "Java"]], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": "OTHER"}
                """;
        JobRequirementExtractor extractor = extractorWith(llmResponse, repository);

        JobRequirementExtraction extraction = extractor.extract(shillaStayJobPosting());

        assertThat(extraction.jobCategory()).isNull();
    }

    // requiredAnyOf는 문자열 배열의 배열이며, 그룹이 없는 공고를 위해 빈 배열을 허용해야 한다(minItems 없음).
    @Test
    @SuppressWarnings("unchecked")
    void extractionSchema_requiredAnyOfIsArrayOfStringArraysAllowingEmpty() {
        Map<String, Object> properties = (Map<String, Object>) JobRequirementExtractor.EXTRACTION_SCHEMA.schema().get("properties");
        Map<String, Object> requiredAnyOf = (Map<String, Object>) properties.get("requiredAnyOf");
        Map<String, Object> group = (Map<String, Object>) requiredAnyOf.get("items");

        assertThat(requiredAnyOf.get("type")).isEqualTo("array");
        assertThat(requiredAnyOf).doesNotContainKey("minItems");
        assertThat(group.get("type")).isEqualTo("array");
        assertThat(group.get("items")).isEqualTo(Map.of("type", "string"));
    }

    // strict 모드는 모든 프로퍼티가 required여야 하고, jobCategory는 enum 값 또는 null로 제한되어야 한다.
    @Test
    @SuppressWarnings("unchecked")
    void extract_callsLlmWithStrictSchemaCoveringAllFields() {
        AtomicReference<JsonSchemaFormat> capturedSchema = new AtomicReference<>();
        LlmClient schemaCapturingClient = new LlmClient() {
            @Override
            public String complete(String systemPrompt, String userPrompt) {
                throw new IllegalStateException("추출 호출은 스키마를 함께 넘겨야 한다");
            }

            @Override
            public String complete(String systemPrompt, String userPrompt, JsonSchemaFormat responseSchema) {
                capturedSchema.set(responseSchema);
                return emptySkillsResponse("\"OTHER\"");
            }
        };
        JobRequirementExtractor extractor = new JobRequirementExtractor(
                schemaCapturingClient, jobRequirementParser, objectMapper, neverCachedExtractionRepository());

        extractor.extract(pasuAiJobPosting());

        Map<String, Object> schema = capturedSchema.get().schema();
        List<String> recordFields = Arrays.stream(JobRequirementExtraction.class.getRecordComponents())
                .map(RecordComponent::getName)
                .toList();
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        Map<String, Object> jobCategory = (Map<String, Object>) properties.get("jobCategory");

        assertThat(schema.get("additionalProperties")).isEqualTo(false);
        assertThat((List<String>) schema.get("required")).containsExactlyInAnyOrderElementsOf(recordFields);
        assertThat(properties.keySet()).containsExactlyInAnyOrderElementsOf(recordFields);
        List<String> expectedJobCategoryValues = new ArrayList<>(Arrays.stream(JobCategory.values()).map(Enum::name).toList());
        expectedJobCategoryValues.add(null);
        assertThat((List<String>) jobCategory.get("type")).containsExactly("string", "null");
        assertThat((List<String>) jobCategory.get("enum")).containsExactlyElementsOf(expectedJobCategoryValues);
    }

    // 라벨링 규칙 1이 기술에서 빼는 업무 도메인·협업 도구·개념어. 이름 전체가 같을 때만 거르므로 "Spring Cloud", "Oracle ERP"는 남는다.
    @Test
    void postProcess_removesTermsExcludedByLabelingRules() {
        List<String> excluded = List.of("ERP", "MTS", "HTS", "그룹웨어", "Slack", "Notion", "Confluence", "VectorDB", "Vector DB",
                "ETL", "Cloud Native", "Cloud-Native", "Public Cloud", "WebSocket", "TCP/IP", "WAS", "slack", " erp ");
        List<String> kept = List.of("MSA", "Windows", "Web", "V8", "APM", "Spring Cloud", "Oracle ERP", "Spring WebSocket", "AWS");
        List<String> all = Stream.concat(excluded.stream(), kept.stream()).toList();
        JobRequirementExtractor extractor = failingExtractor(neverCachedExtractionRepository(), new AtomicInteger());

        JobRequirementExtraction required = extractor.postProcess(rdbmsJobPosting(), new JobRequirementExtraction(
                all, List.of("SQL"), null, null, true, List.of(), List.of(), null));
        JobRequirementExtraction preferred = extractor.postProcess(rdbmsJobPosting(), new JobRequirementExtraction(
                List.of("SQL"), all, null, null, true, List.of(), List.of(), null));

        assertThat(required.requiredSkills()).containsAll(kept).doesNotContainAnyElementsOf(excluded);
        assertThat(preferred.preferredSkills()).containsExactlyElementsOf(kept);
    }

    // 알려진 한계: 택1에서 하나가 걸러져 하나만 남으면 그 기술이 단독 필수가 된다.
    @Test
    void postProcess_choiceWithExcludedTerm_remainingSkillBecomesRequired() {
        JobRequirementExtractor extractor = failingExtractor(neverCachedExtractionRepository(), new AtomicInteger());

        JobRequirementExtraction extraction = extractor.postProcess(rdbmsJobPosting(), new JobRequirementExtraction(
                List.of("SQL"), List.of(List.of("ERP", "Java")), List.of(), null, null, true, List.of(), List.of(), null));

        assertThat(extraction.requiredSkills()).containsExactlyInAnyOrder("SQL", "Java");
        assertThat(extraction.requiredAnyOf()).isEmpty();
    }

    // LLM 응답에 RDBMS 흔적이 없어도 공고 원문을 보고 SQL을 넣어 저장한다. (문장은 지어낸 것)
    @Test
    void extract_rdbmsInRequiredSection_savesRequiredSql() {
        JobRequirementExtractionRepository repository = neverCachedExtractionRepository();
        JobRequirementExtractor extractor = extractorWith(emptySkillsResponse("\"BACKEND_DEVELOPMENT\""), repository);

        JobRequirementExtraction extraction = extractor.extract(rdbmsJobPosting());

        assertThat(extraction.requiredSkills()).containsExactly("SQL");
        assertThat(savedEntity(repository).getRequiredSkills()).isEqualTo("SQL");
    }

    // 보정 이전에 저장된 현재 버전 캐시도 조회할 때 보정하고, LLM은 부르지 않는다.
    @Test
    void extract_cachedWithoutSql_correctsOnReadAndNeverCallsLlm() {
        AtomicInteger llmCalls = new AtomicInteger();
        JobRequirementExtractor extractor = failingExtractor(
                cachedRepository(rdbmsJobPosting(), JobRequirementExtractor.EXTRACTION_PROMPT_VERSION), llmCalls);

        JobRequirementExtraction extraction = extractor.extract(rdbmsJobPosting());

        assertThat(extraction.requiredSkills()).containsExactly("Go", "SQL");
        assertThat(llmCalls).hasValue(0);
    }

    // 재추출에 실패해 옛 버전 캐시를 쓸 때도 같은 보정을 적용한다.
    @Test
    void extract_reextractionFails_correctsStaleCache() {
        JobRequirementExtractor extractor = failingExtractor(
                cachedRepository(rdbmsJobPosting(), JobRequirementExtractor.EXTRACTION_PROMPT_VERSION - 1), new AtomicInteger());

        assertThat(extractor.extract(rdbmsJobPosting()).requiredSkills()).containsExactly("Go", "SQL");
    }

    // 우대로 저장된 캐시도 원문 자격요건에 있으면 조회할 때 필수로 올리고, LLM은 부르지 않는다.
    @Test
    void extract_cachedAsPreferredButInRequiredSection_promotesOnReadAndNeverCallsLlm() {
        AtomicInteger llmCalls = new AtomicInteger();
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(
                new JobRequirementExtractionEntity(rdbmsJobPosting(), new JobRequirementExtraction(List.of(), List.of("Go", "SQL", "Kafka"),
                        null, null, true, List.of(), List.of(), JobCategory.BACKEND_DEVELOPMENT),
                        JobRequirementExtractor.EXTRACTION_PROMPT_VERSION)));

        JobRequirementExtraction extraction = failingExtractor(repository, llmCalls).extract(rdbmsJobPosting());

        assertThat(extraction.requiredSkills()).containsExactly("Go", "SQL");
        assertThat(extraction.preferredSkills()).containsExactly("Kafka");
        assertThat(llmCalls).hasValue(0);
    }

    // 합치기 이전에 저장된 캐시도 조회할 때 합치고, LLM은 부르지 않는다. 필수와 택1에 함께 남으면 기존 중복 규칙대로 택1만 남긴다.
    @Test
    void extract_cachedWithAwsServices_mergesOnReadAndNeverCallsLlm() {
        AtomicInteger llmCalls = new AtomicInteger();
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(
                new JobRequirementExtractionEntity(rdbmsJobPosting(), new JobRequirementExtraction(List.of("EC2", "SQL"),
                        List.of(List.of("AWS", "GCP")), List.of("Amazon S3", "Kafka"),
                        null, null, true, List.of(), List.of(), JobCategory.BACKEND_DEVELOPMENT),
                        JobRequirementExtractor.EXTRACTION_PROMPT_VERSION)));

        JobRequirementExtraction extraction = failingExtractor(repository, llmCalls).extract(rdbmsJobPosting());

        assertThat(extraction.requiredSkills()).containsExactly("SQL");
        assertThat(extraction.requiredAnyOf()).containsExactly(List.of("AWS", "GCP"));
        assertThat(extraction.preferredSkills()).containsExactly("Kafka");
        assertThat(llmCalls).hasValue(0);
    }

    private JobRequirementExtractionRepository cachedRepository(JobPosting jobPosting, int promptVersion) {
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.of(
                new JobRequirementExtractionEntity(jobPosting, new JobRequirementExtraction(List.of("Go"), List.of(),
                        null, null, true, List.of(), List.of(), JobCategory.BACKEND_DEVELOPMENT), promptVersion)));
        return repository;
    }

    private JobPosting rdbmsJobPosting() {
        return new JobPosting(
                JobSource.SARAMIN, "made-up-1", "지어낸회사", "백엔드 개발자", "https://example.com/1", "서울", "신입·경력",
                "학력무관", "Go",
                """
                주요업무
                도서 대여 서버 개발
                자격요건
                Go로 서버를 만들어 본 분
                RDBMS를 다뤄 본 분
                """,
                CloseType.FIXED_DATE,
                LocalDateTime.parse("2026-10-19T23:59:59")
        );
    }

    private String emptySkillsResponse(String jobCategoryJson) {
        return """
                {"requiredSkills": [], "preferredSkills": [], "minYears": null, "maxYears": null, "newGraduateAllowed": true, "requiredCertificates": [], "preferredCertificates": [], "jobCategory": %s}
                """.formatted(jobCategoryJson);
    }

    private JobRequirementExtractor failingExtractor(JobRequirementExtractionRepository repository, AtomicInteger llmCalls) {
        return new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> {
                    llmCalls.incrementAndGet();
                    throw new IllegalStateException("429 Too Many Requests: insufficient_quota");
                },
                jobRequirementParser,
                objectMapper,
                repository
        );
    }

    private JobRequirementExtractionEntity savedEntity(JobRequirementExtractionRepository repository) {
        ArgumentCaptor<JobRequirementExtractionEntity> captor = ArgumentCaptor.forClass(JobRequirementExtractionEntity.class);
        Mockito.verify(repository).save(captor.capture());
        return captor.getValue();
    }

    private JobRequirementExtractor extractorWith(String llmResponse) {
        return extractorWith(llmResponse, neverCachedExtractionRepository());
    }

    private JobRequirementExtractor extractorWith(String llmResponse, JobRequirementExtractionRepository repository) {
        return new JobRequirementExtractor(
                (systemPrompt, userPrompt) -> llmResponse,
                jobRequirementParser,
                objectMapper,
                repository
        );
    }

    private JobRequirementExtractionRepository neverCachedExtractionRepository() {
        JobRequirementExtractionRepository repository = Mockito.mock(JobRequirementExtractionRepository.class);
        Mockito.when(repository.findByJobPostingId(Mockito.any())).thenReturn(Optional.empty());
        return repository;
    }

    private JobPosting pasuAiJobPosting() {
        return new JobPosting(
                JobSource.SARAMIN,
                "55234023",
                "(주)파수에이아이",
                "신입공채 - 서버 / 데이터 및 AI 보안 솔루션 (백엔드, 프론트엔드)",
                "https://www.saramin.co.kr/zf_user/jobs/relay/view?rec_idx=55234023",
                "서울",
                "신입",
                "대졸(4년) 이상(예정자가능)",
                "Java,Spring,RDBMS,SQL,React,Redux,TypeScript,HTTP,MSA,웹보안,CORS,동시성",
                """
                [담당업무]
                - 보안 솔루션 서버 개발

                [주요 기술]
                구체적 기술명(Java, Spring Framework, React.js, TypeScript 등)과 개념 지식(HTTP, 웹 보안(SSL·XSS·CORS), 동시성 프로그래밍 등)을 함께 나열
                """,
                CloseType.FIXED_DATE,
                LocalDateTime.parse("2026-10-25T23:59:59")
        );
    }

    private JobPosting kpfJobPosting() {
        return new JobPosting(
                JobSource.SARAMIN,
                "55219318",
                "한국언론진흥재단",
                "2026년 2차 정규직 신입사원 채용 공고 (IT)",
                "https://www.saramin.co.kr/zf_user/jobs/relay/view?rec_idx=55219318",
                "서울 중구",
                "신입",
                "학력무관",
                "SQL,ERP,그룹웨어,시스템운영,모니터링,데이터베이스,백업복구,장애처리",
                """
                [모집분야] IT 직군, 정규직

                [직무수행내용]
                - 사내 전산 시스템 개발과 운영

                [가점사항]
                - 정보처리 계열 자격증 보유
                """,
                CloseType.FIXED_DATE,
                LocalDateTime.parse("2026-10-20T23:59:59")
        );
    }

    private JobPosting shillaStayJobPosting() {
        return new JobPosting(
                JobSource.SARAMIN,
                "test-shilla-stay",
                "신라에이치엠(주)",
                "신라스테이 호텔분야 신입채용 (더스타팩토리프로그램)",
                "https://example.com",
                "서울",
                "신입/경력",
                "학력무관",
                "호텔,프론트,객실관리",
                """
                [모집분야] 호텔 프론트·객실 관리

                [주요업무]
                - 고객 응대 및 체크인/체크아웃
                - 객실 관리
                """,
                CloseType.FIXED_DATE,
                LocalDateTime.parse("2026-08-10T23:59:59")
        );
    }

    private JobPosting linkAlphaJobPosting() {
        return new JobPosting(
                JobSource.SARAMIN,
                "54428738",
                "(주)링크알파코리아",
                "Backend Engineer (Agent Platform)",
                "https://www.saramin.co.kr/zf_user/jobs/relay/view?rec_idx=54428738",
                "서울 강남구 강남대로 308, 2109호",
                "경력 5년 이상(또는 이에 준하는 실력)",
                "학력무관",
                "Python,TypeScript,LLM,AI Agent,MCP,Claude Code,Cursor,PostgreSQL,AWS,Azure,GCP,React,Next.js",
                """
                [주요업무]
                - AI 에이전트 백엔드 개발

                [자격요건]
                - 백엔드 실무 경력 5년 이상(동등한 역량 포함)
                - Python, TypeScript로 서버 개발 가능
                - LLM 기반 서비스 운영 경험
                """,
                CloseType.FIXED_DATE,
                LocalDateTime.parse("2026-08-15T23:59:59")
        );
    }

    private JobPosting wonTechStopJobPosting() {
        return new JobPosting(
                JobSource.SARAMIN,
                "55205788",
                "원테크스탑 한국지점",
                "IT엔지니어 부문/Web Application 개발&운영",
                "https://www.saramin.co.kr/zf_user/jobs/relay/view?rec_idx=55205788",
                "서울 서초구",
                "신입·경력",
                "대졸(4년) 이상(예정자가능)",
                "Java,Python,Node.js,NestJS,Next.js,React,JSP,PostgreSQL,Oracle,GCP,Git,CI/CD",
                """
                [자격요건]
                - 4년제 대학 졸업(예정)
                - 영어로 업무 소통 가능

                [우대사항]
                - 아래 기술 중 하나 이상 사용 경험: Next.js, React, JSP, NestJS, Node.js, Java, Python, PostgreSQL, Oracle, GCP, Git, CI/CD
                """,
                CloseType.FIXED_DATE,
                LocalDateTime.parse("2026-10-19T23:59:59")
        );
    }
}
