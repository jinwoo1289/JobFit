AI 초안 — 검토: 미완료

# 실제 공고 5건

정답셋에 없는 실제 공고 5건으로 gpt-6-luna(none) + 프롬프트 v7을 확인했다 (2026-12-28, 공고마다 3회). 정답셋 31건과 합치지 않는다.

결과는 [results-v7.md](results-v7.md)에 있다. 필수 F1 0.929, 전체 F1 0.968, 필수↔우대 오류 0건이다. 숫자로 된 합격 기준을 미리 정하지는 않았고, 결과를 본 사람이 합격으로 판단했다.

## 틀린 것과 원인

| 공고 | 놓친 기술 | 원인 |
|---|---|---|
| REAL-02 | 필수 SQL (3회) | 자격요건에 "RDBMS"만 있음. 라벨 규칙은 SQL로 바꾸지만 프롬프트는 RDBMS를 빼라고 함. 필수 목록이 비게 됨 |
| REAL-05 | 필수 SQL (3회) | 위와 같음 ("MySQL, PostgreSQL 등 RDBMS") |
| REAL-02 | 우대 Java, Kotlin (2회) | "Java/Kotlin Spring"에서 Spring만 뽑음. 이유는 모름 |
| REAL-03 | 우대 Protocol Buffers (1회) | 한 회차에서만 빠짐. 이유는 모름 |

## 한계

- **공고 5건, 필수 기술 15개뿐이다.** 한두 개만 달라져도 점수가 크게 움직인다. REAL-03은 필수 기술이 없어 필수 F1에 영향을 주지 않는다.
- **채점이 서비스보다 후하다.** 채점에서는 SQS, EKS, RDS 등을 AWS로 묶는다. 측정 당시 서비스 코드에는 이 묶음이 없어서, AWS 보유자도 "Amazon SQS"와는 일치하지 않았다. 2026-12-30에 후처리(`AwsServiceMerger`)로 서비스에도 묶음을 넣었다. REAL-03은 "AWS"를 한 번도 뽑지 않았지만 "Amazon SQS" 등이 AWS로 묶여 정답이 됐다.

## 파일

- `real_ground_truth.json`: 라벨. 추출 전에 사람이 검수했다.
- `name_mapping.json`: 이름 맞춤. 공고별 맞춤은 라벨의 `equivalents`에 있다.
- `frozen.json`: 추출 전에 남긴 라벨·이름 맞춤·`eval/vocab.json`의 해시. 하나라도 바뀌면 `eval/score_real.py`가 채점하지 않는다.
- 공고 원문(`real_postings.json`)과 LLM 응답은 git에 올리지 않는다. 그래서 다시 채점하려면 로컬 파일이 필요하다.
- 추출할 때만 로컬 DB에 넣고 끝난 뒤 지웠다.
