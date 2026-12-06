# Backend 계측 표준

백엔드 서비스의 로그·메트릭·상관관계 ID 표준. **이 문서를 백엔드 앱 계측 표준의 정본으로 삼는다** — 컨벤션 정본 = `docs/context` 규칙(루트 [conventions.md](../conventions.md) 첫머리)을 따른다.

**범위와 경계**
- 백엔드 앱 계측만 다룬다. AI 파이프라인(생성·검증) 계측은 docs/context의 ai 문서군 소관([../ai/ai-pipeline.md](../ai/ai-pipeline.md)).
- 모듈 구조·의존 규칙·DB-per-service는 [backend-module.md](./backend-module.md), git·CI·SDD 워크플로는 [../conventions.md](../conventions.md) 소관 — 재서술하지 않는다.
- 헬스 프로브(readiness/liveness)는 [backend-module.md](./backend-module.md) §8·미결 10 소관 — 이 문서 범위에서 제외한다.
- 상관관계 헤더(`traceparent`)의 의미·전파 규칙은 이 문서 소관 — [api.md](./api.md)는 이 문서를 링크로 따른다.
- 알람 임계치 수치는 범위 제외. 알람 임계치를 직접 규정한 D-n은 없으며, [../decisions.md](../decisions.md) D-10(검증 AI **자동 반영 임계치**)의 "운영 데이터 누적 후 튜닝" 접근을 유추 적용해 유예한다 — 별도 결정 필요(미결 참조).

## 확정

| 항목 | 내용 | 근거 |
|---|---|---|
| 관측성 체계 | 지표·로그·알림 체계를 갖추고, 임계치 초과 시 알림한다 | [../architecture.md](../architecture.md) 인프라 절 |
| 목적 | 장애 원인 파악·대응 지연 리스크의 완화책 | [../constraints.md](../constraints.md) 리스크 표 Observability 행 |
| 로그 반출 금지 | 로그도 "저장"이다 — 자막·원작 **원문** 로깅 금지(자막은 정제 시 일회성만), 개인정보 평문(채팅 본문·계정 식별 정보) 로깅 금지 | [../constraints.md](../constraints.md) C-2·C-4 |
| 물리 현실 | 레포별 단일 Gradle 프로젝트(레포 물리 분리 완료). **계측 의존성은 아직 미도입**이나, `yris-core-api`는 `SPEC-FDH-26-be-setup`(FDH-109)에서 `spring-boot-starter-actuator`를 도입한다 — Micrometer `MeterRegistry` 빈이 필요해서다(FDH-99가 `yris.curation.i18n.gate.leak` 카운터를 올린다). **프로브 노출 경로·수치는 이 도입에 포함되지 않는다** — 운영 상세로 [backend-module.md](./backend-module.md) §8·미결 10 소관이다 | `yris-core-api/build.gradle`, [../architecture.md](../architecture.md) 드리프트 절 |

로그 반출 금지는 하드 제약(C-2·C-4)의 귀결이라 채택 절차와 무관하게 즉시 구속한다. 계측 표준(로그 스키마·traceId·메트릭 명명·레벨·마스킹)은 확정 — 아래 절이 정본이다.

### 구조화 JSON 로그 — 필수 필드

콘솔에 한 줄 JSON 출력 — 기계 파싱 가능한 공통 스키마로 3서비스(D-14·D-15) 횡단 장애 추적. 수집 도구는 Datadog(D-25) — 이 스키마는 도구와 독립적으로 유효하다.

| 필드 | 값 |
|---|---|
| `timestamp` | ISO-8601, UTC |
| `level` | ERROR·WARN·INFO·DEBUG (기준은 아래 로그 레벨 절) |
| `service` | [../decisions.md](../decisions.md) D-14에 정의된 백엔드 레포명 |
| `traceId` | 요청 상관관계 ID (전파 규칙은 아래) |
| `logger` | 로거(클래스)명 |
| `message` | 사람이 읽는 본문 |

### 상관관계 ID 전파

- 요청 진입 시 `traceId` 수신(없으면 생성) → 해당 요청의 모든 로그에 포함 → 응답 헤더로 반환(FE 에러 리포트에 첨부 가능).
- 형식은 W3C Trace Context(`traceparent`) — 사실상 표준이라 APM 도구(Datadog — D-25)와 독립적으로 유효.
- 서비스 간 HTTP 호출 시 헤더로 전파. 비-HTTP 경로는 🔴 미결 참조.

### 메트릭 명명 — Micrometer 규약

Micrometer는 Spring Boot(D-08)의 표준 메트릭 파사드 — 백엔드 스택의 자연 선택. 측정 항목 목록은 기능 구현을 따라간다(이 절은 명명 규약만).
- 이름은 소문자·점 구분: 예) `yris.progress.updated`(진행도 갱신 — [backend-module.md](./backend-module.md) §5의 확정 동적 API 경로 기준). 단위·서비스명을 이름에 넣지 않는다(단위는 base unit, 서비스 구분은 공통 태그 `service`).
- 분류는 태그로 하되, **회차·사용자 ID처럼 무한 증식하는 값은 태그 금지**(카디널리티 폭발 — 865화 장편에서 실위험).

### 로그 레벨 사용 기준

| 레벨 | 기준 |
|---|---|
| ERROR | 기능 실패 — 사람의 대응 필요 |
| WARN | 자동 복구된 이상 (재시도 성공·폴백 동작) |
| INFO | 상태 전이·요청 요약 — 운영 기본 레벨 |
| DEBUG | 개발 진단 — 운영 기본 off |

### 로그 반출 금지의 구현 세부

금지 자체는 하드 제약(C-2·C-4) — 아래는 지키는 **방법**.
- 사용자 구분이 필요하면 개인 식별 정보 대신 **내부 ID만** 로깅(traceId와 조합해 개인정보 없이 요청 추적).
- 민감 필드는 로깅 파이프라인의 **마스킹 필터**로 차단 — 개별 로그 문장의 재량에 맡기면 사람 실수 한 번이 곧 C-2·C-4 위반. 민감 필드 목록은 구현 시 확정.

## 제안 (팀 미합의 — 채택 시 본문 승격)

현재 없음.

## 미결 🔴

- 🟡 **Datadog 세부** — 도구는 **Datadog 확정**(D-25 🟢: Agent 사이드카 수집, 지표·로그·트레이스·알림, Slack 알람). 유료 티어·로그 보존기간·계측 범위(Infra/APM/Logs)·조직 계정 명의는 미정 — S10에서 구성([../infrastructure.md](../infrastructure.md) 미결정 참조).
- 🔴 **알람 임계치** — 직접 규정한 D-n 없음. D-10(검증 AI 자동 반영 임계치)의 운영 데이터 튜닝 접근을 유추 적용해 유예 중 — 수치는 별도 결정 필요.
- 🔴 **비-HTTP 경로의 상관관계 전파** — 종전엔 "admin→api 데이터 이동 방식"에 종속돼 있었으나 그 미결은 소멸했다(2026-07-15, D-37 — 이동 대신 어드민의 크로스 DB 직접 쓰기). **재정의**: 어드민이 `yris_core`·`yris_guide_gen`에 직접 쓰는 경로(HTTP 요청 밖에서 도는 배치·워커 포함)의 traceId 전파 규칙이 미정이다. 어드민 크로스 DB 접근 수단이 확정되면([backend-module.md](./backend-module.md) 미결 #1) 전파 규칙을 P2에 편입.