# 실제 공고 5건 라벨 검수

라벨은 Claude 초안입니다. **추출 결과를 보기 전에** 원문과 비교해 확인하세요. 기준은 `eval/labeling_rules.md`입니다.

## 1. 더즌(dozn) - 개발본부 백엔드 개발자 (REAL-01)

- **필수:** Java, Spring, Git, SQL
- **우대:** Pro*C, JSP, HTML, CSS, JavaScript, Oracle, MyBatis, ELK, Spring Batch, Quartz
- **이유:** Spring Framework는 Spring으로 정규화. OOP, TCP/IP는 개념어. ELK는 기존 정답(토스페이먼츠)과 같이 하나로 넣음
- **정해 주세요:** ELK를 하나로 볼지, Elasticsearch·Kibana·Beats·Logstash로 나눌지
- [v] 확인함

## 2. 스팬딧(Spendit) - Back-end Engineer (REAL-02)

- **필수:** SQL
- **우대:** Ruby on Rails, Java, Kotlin, Spring, PostgreSQL, MySQL, AWS, Docker, n8n, Zapier, Claude, Cursor
- **이유:** 자격요건의 RDBMS는 SQL로 통합(규칙 5). RESTful API는 개념어. 'Ruby 등 경험은 필수가 아닙니다'라 Ruby는 필수에서 제외하고, [기술 스택]에 있는 Ruby on Rails는 우대. ECS, RDS는 AWS로 묶음
- **정해 주세요:** n8n, Zapier를 기술로 넣을지
- [v] 확인함

## 3. 타다(VCNC) - 서버 개발자 (REAL-03)

- **필수:** 없음
- **우대:** Jenkins, AWS, Kubernetes, Spring Boot, Kotlin, gRPC, Redis, Protocol Buffers, MySQL, Helm, Terraform, Prometheus, PagerDuty
- **이유:** 자격요건에 이름이 적힌 기술이 없어 필수 빈 목록. 자격요건 바로 아래 붙은 [사용기술]은 별도 스택 섹션이라 우대. Kinesis, SQS, RDS, EKS는 AWS로 묶음
- **정해 주세요:** Protocol Buffers를 기술로 넣을지(JSON처럼 데이터 포맷으로 보면 제외)
- [v] 확인함

## 4. 드림어스컴퍼니 - 콘텐츠 플랫폼 백엔드 개발(신입) (REAL-04)

- **필수:** Java, Kotlin, Go, SQL
- **우대:** MySQL, MongoDB, Elasticsearch, RabbitMQ, Kafka, AWS, Docker, FFmpeg, Spring
- **이유:** 'Java, Kotlin, Golang 중 하나'는 셋 다 필수. RDBMS는 SQL로 통합. HTTP, REST는 개념어. Elasticache, SQS, EKS, MWAA, MediaConvert는 AWS로 묶음
- [v] 확인함

## 5. 티맵모빌리티 - Backend Engineer – 모빌리티 서비스 (REAL-05)

- **필수:** Java, Kotlin, Spring, MySQL, PostgreSQL, SQL
- **우대:** AWS
- **이유:** 'Java 또는 Kotlin'은 둘 다 필수. 'MySQL, PostgreSQL 등 RDBMS'는 셋 다 필수(규칙 5). NoSQL은 개념어. 복지에 나온 ChatGPT, Gemini, Claude, Codex는 채용 요건이 아니라 제외
- **정해 주세요:** 복지·팀 문화 섹션에만 나온 AI 도구를 제외하는 기준
- [v] 확인함

## 채점 전에 정해 두는 이름 맞춤

아래 이름은 같은 것으로 봅니다. 결과를 본 뒤에는 바꾸지 않습니다.

- AWS: SQS, EKS, ECS, RDS, Kinesis, ElastiCache, MWAA, MediaConvert (Amazon·AWS가 앞에 붙은 표기 포함)
- 더즌만: ELK = Elasticsearch, Kibana, Beats, Logstash
- Ruby on Rails = Rails, Ruby / Protocol Buffers = Protocol Buffer, Protobuf