# 합성 공고 10건 검수용

**실제 공고가 아니라 Claude가 만든 테스트용 공고입니다.** 회사 이름도 지어낸 것입니다.

공고를 읽고 필수·우대가 맞는지 확인하세요. 기준은 `eval/labeling_rules.md`입니다. 고칠 것이 있으면 라벨 JSON도 함께 고쳐야 합니다.

## 1. (주)모아트레이드 (SYN-01)

**확인하려는 것:** 기본형: 같은 기술이 자격요건과 다른 섹션에 모두 있음

```
[담당업무]
- Java, Spring Boot 기반 창고관리 시스템 API 개발
- Oracle에 쌓인 재고 데이터를 PostgreSQL로 옮기는 작업
- JPA와 QueryDSL을 활용한 조회 성능 개선

[자격요건]
- Java, Spring Boot로 웹 서비스를 만들어 본 분
- SQL을 직접 작성하고 결과를 검증할 수 있는 분
- Git을 이용한 협업 경험

[우대사항]
- Redis, RabbitMQ 사용 경험
- AWS에 서비스를 배포해 본 경험

[기술스택]
Java 21, Spring Boot, JPA, QueryDSL, PostgreSQL, Redis, Jenkins
```

- **필수:** Java, Spring Boot, SQL, Git
- **우대:** Oracle, PostgreSQL, JPA, QueryDSL, Redis, RabbitMQ, AWS, Jenkins
- **이유:** Java·Spring Boot는 담당업무·기술스택에도 있지만 자격요건에 있어 필수
- [v] 확인함

## 2. (주)하람정보기술 (SYN-02)

**확인하려는 것:** 통합 헤더 '자격 및 우대사항'

```
[주요업무]
- 그룹사 포털 기능 개발 및 유지보수
- Vue.js 화면과 Spring 기반 서버 연동
- Oracle 데이터 정합성 점검

[자격 및 우대사항]
- Java와 Spring에 대한 기초 지식 보유자
- JavaScript, TypeScript 사용 가능자
- Vue.js 또는 React 활용 경험자 우대
- Oracle을 다뤄 본 경험이 있으면 좋음
- Docker 사용 경험자 우대
- 정보처리기사 소지자 우대
```

- **필수:** Java, Spring, JavaScript, TypeScript
- **우대:** Vue.js, React, Oracle, Docker
- **이유:** 통합 헤더라 문장 표현으로 구분(규칙 3). '보유자', '가능자'는 필수, '우대', '있으면 좋음'은 우대. 정보처리기사는 자격증
- [v] 확인함

## 3. (주)오늘의서랍 (SYN-03)

**확인하려는 것:** '스택 무관' 나열

```
[주요업무]
- 중고거래 서비스의 서버 기능을 기획부터 배포까지 담당
- NestJS 서버와 MongoDB 운영

[자격요건]
- Spring, Django, Express, FastAPI 등 사용해 온 스택은 무관하며, 직접 만든 서비스를 배포해 본 경험
- Git으로 코드 리뷰를 주고받아 본 분

[우대사항]
- TypeScript로 개발해 본 경험
- Docker, Terraform 사용 경험

[기술 스택]
TypeScript, NestJS, MongoDB, Redis, AWS, Terraform
```

- **필수:** Git
- **우대:** TypeScript, NestJS, MongoDB, Redis, AWS, Docker, Terraform
- **이유:** '스택은 무관'에 붙은 Spring, Django, Express, FastAPI는 예시라 필수·우대 모두 제외
- [v] 확인함

## 4. (주)리드웨이브 (SYN-04)

**확인하려는 것:** 필수 기술이 업무·우대·스택에 반복됨 (v7에서 틀린 유형)

```
[주요업무]
- Claude Code와 Cursor를 활용한 사내 업무 도구 개발
- MCP 서버 개발 및 사내 시스템 연동
- Python 배치 프로그램 유지보수

[필수 자격]
- Python으로 프로그램을 작성할 수 있는 분
- Claude Code, Cursor를 프로젝트에 사용해 본 분
- AWS, GCP 중 하나 이상의 클라우드 사용 경험

[우대사항]
- Claude Code를 팀 단위로 도입해 본 경험
- AWS 비용을 줄여 본 경험
- LangChain 사용 경험

[사용 기술]
Python, FastAPI, PostgreSQL, AWS, LangChain
```

- **필수:** Python, Claude Code, Cursor, AWS, GCP
- **우대:** MCP, LangChain, FastAPI, PostgreSQL
- **이유:** Claude Code·Cursor·AWS·Python은 다른 섹션에도 나오지만 필수 자격에 있어 필수. 'AWS, GCP 중 하나 이상'은 둘 다 필수
- [v] 확인함

## 5. (주)나란히헬스 (SYN-05)

**확인하려는 것:** 일상 표현 헤더 + 자격 섹션 안의 우대 문장

```
[합류하면 담당할 업무]
- Kotlin으로 작성된 예약·접수 서버 개발
- Elasticsearch를 이용한 병원 검색 품질 개선

[이런 분을 찾고 있어요]
- Java나 Python 중 하나로 백엔드 기능을 구현해 본 분
- MySQL 사용 경험이 있는 분
- Spring Boot를 다뤄 봤다면 더 좋습니다
- 모르는 것을 숨기지 않고 질문하는 분

[이런 경험이 있으면 더 좋아요]
- Kafka로 메시지를 처리해 본 경험
- Kubernetes 환경에 배포해 본 경험
```

- **필수:** Java, Python, MySQL
- **우대:** Kotlin, Elasticsearch, Spring Boot, Kafka, Kubernetes
- **이유:** 헤더가 일상 표현. 'Java나 Python 중 하나'는 둘 다 필수. Spring Boot는 자격 섹션 안이지만 '더 좋습니다'라 우대
- [v] 확인함

## 6. 브릿지알림(주) (SYN-06)

**확인하려는 것:** 자격요건에 기술 없음

```
[주요업무]
- Node.js로 작성된 알림 발송 서버를 Java, Spring Boot로 옮기는 작업
- Redis를 활용한 중복 발송 방지 기능 개발
- 발송 실패 원인 분석과 재처리

[자격요건]
- 문제의 원인을 끝까지 찾아본 경험이 있는 분
- 새로운 기술을 배우는 데 거부감이 없는 분
- 동료에게 자신의 생각을 글로 설명할 수 있는 분

[우대사항]
- 대량 발송 시스템을 운영해 본 경험
- 오픈소스에 기여해 본 경험
```

- **필수:** 없음
- **우대:** Node.js, Java, Spring Boot, Redis
- **이유:** 자격요건은 태도 문장뿐이라 필수 빈 목록. 주요업무에만 있는 기술은 우대
- [v] 확인함

## 7. 한빛산업정보원 (SYN-07)

**확인하려는 것:** 공공기관 NCS 헤더 (v7에서 틀린 유형)

```
[직무수행내용]
- Tomcat, Oracle 기반 행정정보시스템 운영
- 대표 홈페이지 콘텐츠 관리 및 장애 대응

[필요지식]
- Java 프로그래밍 언어에 대한 지식
- 관계형 데이터베이스 구조에 대한 이해
- 개인정보 보호 관련 법령

[필요기술]
- SQL 작성 기술
- Linux 서버 운영 기술
- 문서 작성 기술

[필요태도]
- 보안 규정을 준수하는 자세

[가점사항]
- 정보처리기사, 정보보안기사 소지자
```

- **필수:** Java, SQL, Linux
- **우대:** Tomcat, Oracle
- **이유:** NCS [필요지식]·[필요기술]은 필수. 관계형 데이터베이스는 SQL로 통합. 자격증 제외
- [v] 확인함

## 8. (주)스텔라오토 (SYN-08)

**확인하려는 것:** 신입/경력 조건 분리

```
[담당업무]
- C# 기반 장비 제어 프로그램 개발
- MSSQL을 사용하는 생산 이력 조회 기능 개선

[자격요건 - 신입]
- C# 또는 C++ 개발 경험이 있는 분
- SQL에 대한 기초 지식

[자격요건 - 경력]
- 관련 경력 3년 이상
- WPF로 화면을 개발해 본 분
- Oracle 성능 개선 경험

[우대사항]
- Python으로 테스트를 자동화해 본 경험
- Git 사용 경험
```

- **필수:** C#, C++, SQL
- **우대:** MSSQL, Python, Git
- **이유:** 신입 조건만 라벨링(규칙 8). 경력에만 있는 WPF·Oracle은 제외
- [v] 확인함

## 9. (주)데이터나루 (SYN-09)

**확인하려는 것:** '학습 가능' 나열 (이미 기록해 둔 미해결 문제)

```
[주요업무]
- Airflow로 데이터 수집 작업 관리
- BigQuery에 적재된 데이터의 품질 점검

[자격요건]
- Python으로 데이터를 가공해 본 분
- SQL로 원하는 데이터를 조회할 수 있는 분
- Linux 명령어를 사용할 수 있는 분

[우대사항]
- Docker 사용 경험

[입사 후 교육]
- Spark, Snowflake, dbt는 입사 후 업무에 따라 학습 가능합니다
```

- **필수:** Python, SQL, Linux
- **우대:** Airflow, BigQuery, Docker
- **이유:** '학습 가능'이 붙은 Spark, Snowflake, dbt는 필수·우대 모두 제외(규칙 2)
- [v] 확인함

## 10. (주)청목생활 (SYN-10)

**확인하려는 것:** 기술 이름이 전혀 없음

```
[모집부문]
- IT부문 (시스템 개발 및 운영)

[주요업무]
- 전사 ERP와 그룹웨어 운영
- 매장 시스템과 본사 시스템 간 API 연동 관리
- 클라우드 전환 과제 참여

[자격요건]
- 4년제 대학교 졸업자 또는 2027년 2월 졸업예정자
- 전공 무관, IT에 관심이 많은 분
- 해외여행에 결격사유가 없는 분

[우대사항]
- 정보처리기사, SQLD 소지자
- 어학 성적 우수자
```

- **필수:** 없음
- **우대:** 없음
- **이유:** 이름이 적힌 기술 없음. ERP·그룹웨어는 업무 대상, API·클라우드는 개념어, SQLD는 자격증. 기술을 지어내는지 보는 공고
- [v] 확인함