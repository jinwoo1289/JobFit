---
name: start
description: 작업 이름 한 줄을 받아 최신 main에서 브랜치를 만들고, 문서에서 해당 작업을 찾아 작업 문서 초안(작업·배경·범위·범위 밖·완료 기준)을 채운 뒤 확인을 받는다.
argument-hint: "<작업 이름 한 줄>"
disable-model-invocation: true
---

# /start — 작업 시작

입력: `$ARGUMENTS`

이 명령은 **작업 문서 초안을 만들고 내 확인을 받는 것까지만** 한다.
확인을 받기 전에는 파일을 만들거나 수정하지 않는다 (코드·문서 모두). 브랜치 생성만 예외.

입력이 비어 있으면 "작업 이름을 한 줄로 알려 주세요"라고만 답하고 멈춘다.

## 1. 현재 상태 확인 — 문제가 있으면 멈춘다

아래를 실행해 결과를 보여 준다.

```bash
git status --short
git branch --show-current
git fetch origin
git log --oneline @{u}..HEAD          # upstream이 있을 때
git log --oneline origin/main..HEAD   # upstream이 없을 때
```

다음 중 하나라도 해당하면 **브랜치를 만들지 말고 멈춰서** 무엇이 남았는지 보여 준 뒤 어떻게 할지 묻는다.

- 커밋하지 않은 변경이나 추적하지 않는 파일이 있다.
- upstream이 있는데 push하지 않은 커밋이 있다 (`@{u}..HEAD`가 비어 있지 않음).
- upstream이 없는데 origin/main에 없는 커밋이 있다 (한 번도 push하지 않은 작업).

이유: PR #8 때 로컬에만 있던 커밋 3개가 push되지 않은 채 머지되어 배포에서 빠졌다.
새 작업을 시작하는 순간이 남은 커밋을 잡을 마지막 기회다. 직접 stash·reset·삭제하지 않는다.

## 2. 최신 main에서 브랜치 만들기

```bash
git switch main
git pull --ff-only origin main
git switch -c <prefix>/<slug>
```

- prefix는 Conventional Commits 타입에서 고른다: `feat` / `fix` / `refactor` / `test` / `docs` / `chore`.
- slug는 영문 소문자·하이픈 2~4단어.
- `pull --ff-only`가 실패하면 멈추고 보고한다 (로컬 main이 갈라진 것).
- 같은 이름의 브랜치가 이미 있으면 만들지 말고 묻는다.

## 3. 문서에서 작업 찾기

입력의 핵심 낱말로 아래를 순서대로 검색한다 (Grep 사용, 읽기만).

1. `docs/ai/` — 특히 `async-roadmap.md`의 단계별 상세·각 단계에서 정할 것
2. `docs/journal/` — "후속", "다음 작업", "반복 작업 메모", "TODO"
3. `docs/decisions/`, `docs/troubleshooting/`
4. `README.md`, `CLAUDE.md`
5. 필요하면 관련 코드 위치만 확인 (`src/` 읽기만, 수정 금지)

탐색이 넓어지면 Explore 서브에이전트에 맡기고 결론만 받는다.

## 4. 초안 보여 주기 (채팅으로만, 파일로 쓰지 않는다)

```
브랜치: <만든 브랜치>

작업: <한 줄>
배경: <왜 하는지 1~2줄>
범위: <건드릴 패키지/파일>
범위 밖: <건드리지 말 것>
완료 기준: <테스트 이름 또는 측정 수치>

근거:
- <항목>: <파일:줄>
추정: <문서에 없어서 내가 채운 항목과 이유>
CLAUDE.md 확인: <테스트 먼저 대상인지 / LLM 호출 수 변화 가능성 / 설정·스키마·의존성 변경 승인 필요 여부>
```

- 모든 항목에 근거(파일:줄)를 단다. 문서에 없는 내용은 "추정"으로 따로 표시한다.
- 문서에서 작업을 찾지 못했으면 그렇게 말하고, 추정만으로 채운 초안임을 맨 위에 밝힌다.
- 범위가 하나의 PR로 크면 나누는 안을 함께 제안한다 (CLAUDE.md "한 번에 하나").

마지막 줄은 항상: **"이 초안으로 진행할까요? 고칠 부분을 알려 주세요. 확인 후 변경 계획을 보여 드릴게요."**

확인을 받으면 CLAUDE.md 작업 방식 2번(계획 먼저)으로 넘어간다. 초안 단계에서 구현하지 않는다.
