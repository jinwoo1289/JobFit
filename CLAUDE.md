# JobFit

실제 채용공고를 seed·등록 API로 입력받아 사용자 조건·가중치 기반으로 적합도를 계산하고 판단 근거를 제공하는 서비스.
핵심 원칙: **LLM은 요건 추출만, 판정은 규칙 기반 코드.** 이 원칙을 깨는 변경은 제안만 하고 구현하지 않는다.

## 기술 스택

- Spring Boot 4 + JPA + PostgreSQL 16(로컬, docker-compose 15432) / Render는 PostgreSQL 18
- Java 21, Gradle

## 패키지 구조

```
domain/{도메인}/{controller,service,repository,entity,dto,exception}
domain/{도메인}/{client,vo,config}   (필요한 도메인만)
global/
```

공통 관심사(전역 예외 처리 등)는 `global/` 아래에 둔다.

## 컨벤션

- DTO는 record로 작성하고, `toEntity()` / `from()` 정적 팩토리로 엔티티 변환 책임을 DTO에 둔다.
- 예외는 도메인별 커스텀 예외(`domain/{도메인}/exception`)로 정의하고, `global/exception/GlobalExceptionHandler`에서 상태 코드로 매핑한다.
- 커밋 메시지는 Conventional Commits를 따른다 (`feat:`, `refactor:`, `fix:` 등).
- 시간은 `Clock` 주입으로만 다룬다 (`LocalDateTime.now()` 직접 호출 금지). 경과 시간 측정은 `System.nanoTime`을 쓴다 (고정 `Clock`에서는 경과 시간이 0이 되므로).

## 작업 방식 (AI가 반드시 지킬 것)

1. **작업 시작 시** 내가 준 작업 문서(`docs/ai/` 또는 이슈)의 범위만 한다. 범위 밖 수정이 필요하면 멈추고 먼저 말한다.
2. **계획 먼저 (규모별)**:
   - 바로 진행: 파일 1개, 동작 변경 없음 (오타·이름 변경·주석·포맷)
   - 계획 먼저 보여 주고 승인: 파일 2개 이상, 또는 동작이 바뀌는 변경, 또는 판단이 애매할 때
   - 계획은 변경할 파일 목록과 접근 방식을 5줄 이내로
3. **테스트 먼저 (해당 시)**: 장애 처리(LLM 실패·타임아웃·재시도·메시지 유실/중복)와
   비즈니스 로직(판정·점수·추출 후처리) 변경은 테스트를 먼저 작성해 실패를 확인한 뒤 구현한다.
   DTO·설정·단순 CRUD는 구현 후 필요한 만큼만 테스트한다.
4. **한 번에 하나**: 한 브랜치·한 PR = 하나의 변경. 리팩터링과 기능 추가를 섞지 않는다.
5. **끝나면** `./gradlew test` 결과와 함께 다음을 요약한다: 바꾼 것 / 바꾸지 않은 것 / 확신이 없는 부분 / 내가 직접 확인해야 할 것.
6. 의존성 추가, 스키마 변경, 설정(`application*.properties`) 변경은 이유를 먼저 설명하고 승인받는다.

## 금지

- LLM 호출을 늘리는 변경을 말없이 넣지 않는다 (크레딧 제한). 호출 수가 바뀌면 반드시 명시.
- 판정·점수 로직을 LLM에 넘기지 않는다.
- 테스트를 지우거나 `@Disabled`로 통과시키지 않는다.
- 실제 구현하지 않은 기능을 README·문서에 쓰지 않는다.
- `eval/ground_truth.json` 라벨을 수정하지 않는다.
- 저장된 인증 정보(토큰·자격 증명)를 직접 꺼내 쓰지 않는다. 필요한 도구가 없으면 멈추고 말한다.
- PR 본문·커밋 메시지에 `Generated with Claude Code`, `Co-Authored-By` 같은 생성 표시를 넣지 않는다.

## 문서 위치

- `docs/journal/` 일일 기록, `docs/decisions/` 설계 결정, `docs/troubleshooting/` 문제 해결 — AI가 초안을 쓰고 내가 전부 검토한다. 면접에서 내 말로 설명할 수 있는 내용만 남기고, "AI가 틀린 것"·"결정 이유"는 실제 있었던 일인지 반드시 확인한다.
  - journal 검토 표시는 파일 맨 위에 하나만 둔다 (`> AI 초안 — 검토: 미완료` / `검토: 완료(날짜)`). 새 섹션이 붙으면 미완료로 되돌리고, 다 읽은 뒤 완료(날짜)로 바꾼다.
- `docs/ai/` AI가 쓴 참고 문서(로드맵·작업 흐름 등). 첫 줄에 `AI 초안 — 검토: 미완료` 또는 `검토: 완료(날짜)` 표시.

## 자주 쓰는 명령

```bash
docker compose up -d          # 로컬 Postgres (15432)
./gradlew test
./gradlew bootRun --args='--spring.profiles.active=dev'
python eval/score.py eval/predictions/v0.1.json   # 추출 정확도 채점 (eval/README.md 참고)
```