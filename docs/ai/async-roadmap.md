AI 초안 — 검토: 완료(2026-12-22, 단계 표까지. 상세는 단계별 착수 시 검토)

# 요건 추출 비동기화 로드맵

## 현재 구조 (2026-12-22 기준)

- 공고 등록(`JobPostingService.create`)은 저장만 하고 추출하지 않는다.
- 추출은 **평가 시점**에 일어난다: `EvaluationService.evaluate` → `JobRequirementExtractor.extract`.
- 그래서 캐시가 없는 공고가 섞이면 평가 요청 하나가 LLM 호출 N번을 기다린다 (캐싱 전 52.6초 측정치가 그 증거).
- `OpenAiLlmClient` 타임아웃은 추가 완료(PR #7), LLM 호출별 토큰·소요 시간 기록도 완료(PR #11). 기준선 측정 완료(2026-12-27 `gpt-4o`, 결과는 `docs/journal/2026-12-27.md`). 1단계 전후 비교에는 2027-01-02 `gpt-6-luna` 기준선을 씀(`docs/journal/2027-01-02.md`).

## 목표

추출을 평가 경로에서 떼어 **등록 시점에 비동기로** 돌리고, 평가는 이미 추출된 결과만 읽는다.
각 단계는 앞 단계의 한계를 직접 재현해 보고 넘어간다 — 이 "한계 → 다음 단계" 흐름이 면접 서사가 된다.

| 단계 | 하는 것 | 이 단계의 한계 (다음 단계로 가는 이유) |
|---|---|---|
| 0 | 타임아웃 추가, 토큰·응답 시간 기준선 측정 | 평가 요청이 여전히 LLM을 기다림 |
| 검증 강화 | 추출 회귀 테스트, 판정 불변식 테스트 | 비동기로 구조를 바꾸기 전에 추출 정확도·판정 결과가 그대로인지 확인할 안전망이 필요 |
| 모델 교체 | 종료 예정인 `gpt-4o`(2027-01-14)를 다른 모델로 교체, 기준선 재측정 | 평가 요청이 여전히 LLM을 기다림. 1단계 전후 비교는 새 모델 기준선으로 해야 함 |
| 1 | `@TransactionalEventListener(AFTER_COMMIT)` + `@Async`(제한된 스레드풀)로 등록 후 추출 | 커밋 후 비동기 작업 전에 서버가 죽으면 이벤트 유실 |
| 2 | Transactional Outbox 테이블 + 폴러 | 폴러가 DB를 계속 긁음, 처리량 확장 어려움, 서비스 분리 불가 |
| 3 | Outbox 릴레이 → Kafka, **Kotlin 추출 워커 서비스**가 소비 | 워커가 아직 메인 DB(추출 캐시)를 같이 씀 |
| 4 | 워커 DB 분리, 독립 배포, 장애 격리 테스트 → MSA 조건 충족 | — |

1·2단계는 Kafka 없이 돌아가므로 그대로 Render `render` 프로필 모드가 된다.

## 단계별 상세

### 0단계 — 준비
- `OpenAiLlmClient` connect/read 타임아웃 설정 + 타임아웃 시 `LlmCallBreaker` 실패로 집계되는지 테스트
- LLM 호출마다 usage(입력/출력 토큰, 소요 시간)를 DB에 기록 → 평가 1회당 토큰·비용·응답 시간 기준선
- 완료 기준: 기준선 숫자가 `docs/journal`에 기록됨

### 검증 강화 — 비동기 1단계 전
- ① 추출 회귀 테스트: 저장된 raw(`eval/predictions/v0.1.json`)에 현재 후처리를 적용해 정답셋으로 채점, 기준(`eval/regression-baseline.json`)보다 떨어지면 `./gradlew test` 실패. LLM 호출 0회 (브랜치 `test/extraction-regression`). 2026-12-27 모델 교체 PR에서 기준 raw를 `eval/model-comparison/predictions/luna-none-v7-r2.json`으로 바꿈
- ② 판정 불변식 테스트: 아직 범위·불변식 목록 미정 (착수 시 정할 것)

### 모델 교체 + 기준선 재측정 — 비동기 1단계 전
- 이유: `gpt-4o`와 `gpt-4o-mini`의 API가 2027-01-14에 종료됨 ([OpenAI deprecations](https://developers.openai.com/api/docs/deprecations), 2026-12-27 확인). **종료일 전에 배포까지 끝내야 함**
- 새 모델: `gpt-6-luna`(추론 없음) + 추출 프롬프트 v7. 비교 결과는 `eval/model-comparison/README.md`, 결정과 되돌리기 절차는 `docs/decisions/2026-12-27-llm-model-replacement.md`
- 새 모델로 정답셋 추출 정확도를 다시 채점해 `gpt-4o` 결과와 비교
- 기준선을 2026-12-27과 같은 시나리오(A~D, 공고 등록)로 다시 측정
- 완료 기준: 새 모델의 정확도·기준선 숫자가 기록되고, 배포된 서비스가 새 모델을 씀
- 완료(2027-01-02): 정확도 재채점, 배포, 기준선 재측정. 기준선 결과는 `docs/journal/2027-01-02.md`
- 정확도(정답셋 31건, 2026-12-28 라벨, 3회 평균). 출처는 `README.md` "SQL·필수·우대 보정 효과"와 `eval/model-comparison/README.md`
  - 모델·프롬프트 교체(`gpt-4o` v6 → `gpt-6-luna` v7): 통합 F1 0.913 → 0.935, 필수 F1 0.801 → 0.896
  - 후처리까지 모두 적용(기준선을 잰 코드와 같은 후처리): 통합 F1 0.966, 필수 F1 0.963. 저장된 v7 응답을 채점한 값이며, 기준선을 잴 때의 추출 결과를 채점한 것은 아님

| 시나리오 (로컬, 공고 40개) | gpt-4o (2026-12-27) | gpt-6-luna (2027-01-02) | LLM 호출 |
|---|---|---|---|
| A: 캐시 없음 (1회 측정) | 120.86초, $0.587 | 117.92초, $0.0138 | 80 |
| B: 추출만 캐시됨 (1회 측정) | 55.05초, $0.176 | 55.37초, $0.0023 | 40 |
| C: 모두 캐시됨 | 평균 0.49초 (0.331~0.619, 3회) | 평균 0.40초 (0.336~0.468, 5회) | 0 |
| D: 공고 1개만 캐시 없음 (5회) | 평균 3.08초, $0.013 | 평균 3.02초, $0.0002 | 2 |
| 공고 등록 (5회) | 중앙값 19.2ms | 중앙값 20.2ms | 0 |

### 1단계 — 프로세스 내 비동기
- `JobPosting`에 추출 상태 추가: `PENDING → EXTRACTING → EXTRACTED / FAILED`
- 등록 트랜잭션 커밋 후 이벤트 → `@Async` 추출 (ThreadPoolTaskExecutor, 코어/큐 크기 명시, 큐 초과 시 정책 결정)
- 평가는 `EXTRACTED`만 점수 계산, 나머지는 "분석 중" / "분석 실패" 표시 (LLM 호출 0회)
- 장애 테스트 먼저: ① 추출 중 LLM 실패 → `FAILED`, 재시도 API로 복구 ② 커밋 직후 앱 종료 → `PENDING`에 영원히 남는 것을 **재현해서 기록** (2단계 근거)
- 완료 기준: 평가 응답 시간이 LLM과 무관해진 것 수치로 확인

### 2단계 — Transactional Outbox
- `outbox_event(id, aggregate_id, type, payload, status, created_at, attempts)` — 공고 저장과 같은 트랜잭션에 INSERT
- 폴러가 `SELECT ... FOR UPDATE SKIP LOCKED`로 가져가 처리 → at-least-once
- 멱등성: 추출 캐시 키 = (공고 본문 해시, prompt_version). 같은 이벤트가 두 번 와도 LLM 호출 1번
- 장애 테스트: 1단계 ②와 같은 시나리오에서 재기동 후 유실 0건, 중복 처리 시 LLM 호출 증가 0
- 완료 기준: "유실 N건 → 0건" 기록

### 3단계 — Kafka + Kotlin 워커
- 추출 워커는 처음부터 **별도 Kotlin(Spring Boot) 서비스**로 만든다 — Java로 만들고 나중에 옮기면 같은 걸 두 번 짬
- 메인(Java)은 Outbox 릴레이·평가만, 워커(Kotlin)는 추출·LLM 호출만 담당
- docker-compose에 Kafka(KRaft 단일 노드) 추가
- 토픽: `job.extraction.requested`, `job.extraction.completed`, DLT
- 파티션 키 = jobPostingId (같은 공고 재추출 순서 보장)
- 컨슈머 멱등성은 2단계 캐시 키 재사용 + 처리 완료 이벤트 ID 기록
- 장애 테스트: 워커 중단 → 메인 정상 동작 → 재기동 시 밀린 메시지 처리 / 같은 메시지 중복 전달
- k6: 공고 대량 등록 시 컨슈머 수·파티션 수별 처리량·지연
- 완료 기준: 처리량·지연 표 + 장애 시나리오 기록

### 4단계 — MSA 조건 갖추기
- 추출 캐시를 워커 전용 DB로 이동, 메인은 `job.extraction.completed` 이벤트로만 결과 수신 (워커 DB 직접 조회 금지)
- 독립 배포: docker-compose에서 서비스별 이미지·재시작
- 장애 격리 테스트: 워커를 꺼도 메인은 등록·평가(분석 중 표시) 정상, 재기동 시 밀린 메시지 처리
- 서비스가 2개뿐이라 이력서엔 "MSA"보다 "서비스 분리·이벤트 기반 아키텍처(Java·Kotlin)"로 표현

## 각 단계에서 정할 것 (내가 직접 `docs/decisions/`에)
- 1단계: 스레드풀 크기·큐 초과 정책, FAILED 재시도는 자동인가 수동인가
- 2단계: 폴링 주기, 최대 재시도 횟수, 완료된 outbox 행 정리 시점
- 3단계: 파티션 수, DLT로 보낼 조건, 오프셋 커밋 시점