# 시스템 아키텍처 (개요)

세부 설계는 `architecture/`(상세 아키텍처 문서, **작성 예정**)와 각 레포의 `CLAUDE.md`/`README.md`에 있다. 이 문서는 **AI가 한눈에 전체 구조를 잡기 위한 지도**다.

## 레포 구성 — 멀티 레포 워크스페이스

모노레포가 아니다. 워크스페이스 루트(meta-repo) 아래 독립 git 레포들이 있고, 루트는 워크스페이스 설정만 추적한다.

**서비스 단위 레포 세분화가 확정됐다**(→ [decisions.md](./decisions.md) D-14). 메타 레포 `yris`(프로젝트 셋업용, 이 워크스페이스 루트) 아래 docs·infra·ops 포함 11개:

| 트랙 | 레포 | 역할 | 스택 |
|---|---|---|---|
| docs | `yris-docs` | **SDD 산출물** — PRD·아키텍처·스펙·의사결정·이 컨텍스트 | 문서 |
| frontend | `yris-core-web` | 인증/가이드 프론트엔드 — 사용자 웹 SPA (가이드·검색·메인) | React SPA (**Vite 8 · React 19 · TS 6** — TanStack Router·Query, Zustand, MSW, Zod, Tailwind 4 → [frontend/conventions.md](./frontend/conventions.md)) |
| frontend | `yris-admin-web` | 어드민 프론트엔드 (검수·게시 UI) | React SPA |
| frontend | `yris-cowatch-extension` | 같이보기 익스텐션 — 크롬 확장, OTT 사이드바 (2차+) | 미정 |
| backend | `yris-core-api` | 인증/가이드 서버 — 가이드 조회(게이팅)·검색·진행도·**auth 통합** | Spring Boot |
| backend | `yris-admin-api` | 어드민 서버 — 생성 요청·검수·게시 | Spring Boot |
| backend | `yris-cowatch-api` | 채팅 서버 — 같이보기 방·영상 싱크·채팅 (2차+) | Spring Boot |
| ai | `yris-guide-generator` | 가이드 생성 파이프라인 서버 | Python(프레임워크 미정) |
| ai | `yris-chatbot-api` | 챗봇 서버 — RAG 챗봇 (2차) | Python(프레임워크 미정) |
| infra | `yris-infra` | AWS 인프라 정의 (IaC) — 배포 토폴로지는 [infrastructure.md](./infrastructure.md) | Terraform |
| ops | `yris-cowatch-bot` | 같이보기 시계 봇 서버 — 감독(`:8090`)이 봇마다 자식 프로세스를 띄워, 시계로 계산한 위치를 방장 보고로 보내 공개방을 유지. 어드민 「봇 방」에서 추가·실행·중지(FDH-307), 운영 ECS Fargate 1대(ALB 없음, Cloud Map `<redacted>`). 설계는 [story/fdh-307-시계-봇-방-관리](../story/fdh-307-시계-봇-방-관리/architecture.md) | Node 24 · TypeScript (빌드 없이 실행, @stomp/stompjs) |

**템플릿 레포(메타 레포 밖, 조직 레벨)**: `yris-spring-api-template`(Spring BE 템플릿) · `yris-react-web-template`(React FE 템플릿) — 서비스 레포 생성 시 시작점.

- 백엔드 3개 레포는 **같은 내부 아키텍처(단일 모듈 + 도메인 패키지별 레이어드, MSA)를 공유**한다 → [decisions.md](./decisions.md) D-16, [backend/backend-module.md](./backend/backend-module.md).
- ✅ **서비스 레포 물리 분리 완료(2026-07-23 실측)** — 9개 레포가 각각 독립 git·독립 원격으로 실재한다(`yris-docs`·`yris-core-api`·`yris-admin-api`·`yris-cowatch-api`·`yris-core-web`·`yris-admin-web`·`yris-cowatch-extension`·`yris-chatbot-api`·`yris-guide-generator`). 종전의 `docs`·`backend`·`frontend`·`ai` 4폴더 구조는 **소멸**했다. 단 `yris-infra`는 아직 워크스페이스에 없고, `yris-chatbot-api`·`yris-cowatch-extension`은 **레포만 있고 비어 있다**(커밋 0). 각 레포의 내용 진척은 아래 드리프트 참고.

### 크로스 레포 규칙
- **git 작업은 반드시 해당 하위 레포 기준**으로 한다 (`git -C yris-core-api ...`). 루트에서 하위 레포 코드를 meta-repo에 커밋하지 않는다.
- 코드 인용/경로는 **워크스페이스 루트 기준 상대경로**: 예) `yris-core-api/src/main/java/com/yris/...`, `yris-core-web/src/routes/...`.
- 다른 레포를 파악할 땐 그 레포의 `CLAUDE.md`/`README.md`를 **먼저** 읽고 필요한 부분만 코드로 들어간다.

## 가장 중요한 아키텍처 원칙 — AI는 "생성 시점"에만

> **사용자 조회 경로에서는 AI를 호출하지 않는다.** AI는 가이드 **데이터를 만드는 단계**에서만 쓰고, 그 결과를 검증·저장한다. 사용자는 **저장된 고정 데이터**를 조회한다.

- 이유: 비용·지연·환각·스포일러 통제. 실시간 LLM 답변은 회차 누출 리스크가 크고 비싸다.
- **예외 — 회차 제한 대화(AI 챗봇·회차추론, 2차)**: RAG로 질의 시점에 답을 만든다. 단, 컨텍스트를 **현재 회차 이하로 제한**하고 답변 불가 시 안전하게 거절(D-03).

## 데이터 흐름 (3개의 경로)

```
[A. 생성(오프라인/비동기)]  외부 소스(Fandom 등) + 자막 ──▶ AI 파이프라인(ai/) ──▶ 검증 AI ──▶ 사람 검수 ──▶ 게시 승격(BE 소유) ──▶ 고정 가이드 데이터(published만)
[B. 서빙(온라인/동기)]      사용자 ──▶ 회차별 정적 페이지 서빙(게이팅은 생성 시점에 적용됨) ──▶ frontend 렌더(10블록)
[C. 실시간(온라인/상태유지)] 사용자 ──▶ 같이보기(방·영상싱크·채팅) + 모더레이션  (2차 MVP~3차 배포)
```

- **A(생성)**: 외부 데이터를 정제해 컴포넌트별로 추출한다.
- **B(서빙)**: 회차별 **정적 페이지** 서빙. 게이팅(노출 범위)은 조회 시점이 아니라 **생성·게시 시점에** 회차별 페이지로 미리 구워진다. → [decisions.md](./decisions.md) D-17, [domain.md](./domain.md)
- **C(실시간)**: 영상 싱크·채팅. 프로젝트 최고 난이도(실시간 상태 동기화가 까다롭다).

## 인프라 (목표 구성)

> AWS 배포 토폴로지 전체(다이어그램·페이즈별 도입·비용)는 [infrastructure.md](./infrastructure.md) 참고.

- **백엔드 호스팅**: 컨테이너 기반 클라우드 배포 지향(확장성).
- **프론트 — CSR SPA + 정적 자산·CDN 배포** (확정 — 구 결정 로그의 D-40 두 번째 정의, 상세 근거·파급은 `story/FDH-26/architecture.md` §6 LD-7): `yris-core-web`은 현 Vite 스캐폴드 그대로 CSR SPA를 유지하고, 메인에 SSR도 빌드타임 프리렌더도 도입하지 않으며 **메인을 SEO 대상으로 두지 않는다** — 1차 SEO의 롱테일은 D-17이 정한 회차별 정적 가이드 페이지가 지고, 메인은 관문 화면이다. **구속 범위**: core-web 위에 서는 전 웹 스토리(가이드·검색·인증·진행도)가 이 셸을 공유하고, 배포 형태(정적 자산 + CDN — FDH-10)가 여기 묶인다. **성능 목표도 이 전제 위에 선다**: LCP ≤ 2.5s · CLS ≤ 0.1 · 서빙 API p95 < 300ms(계측은 Datadog). **기각**: SSG — 어드민 편성이 빌드 시점에 고정돼 게시가 재빌드 전까지 반영되지 않는데, 그렇게 사서 얻는 SEO가 메인엔 필요 없다. / SSR — Node 런타임이 "프론트 = 정적 자산 + CDN" 전제를 뒤집고 ECS 태스크·배포·관측이 함께 늘어난다. **되돌릴 조건**: 가이드 서빙이 SEO를 지지 못하게 되면(D-17 정적 페이지 모델 후퇴) 전제가 깨지므로 재검토.
- **DB**: 저장소 분담(세부는 [infrastructure.md](./infrastructure.md)) — **단일 RDS PostgreSQL 인스턴스 + 논리 DB 3개**(2026-07-15 D-37로 개정 — D-15의 서비스별 논리 DB 1·2·5항 대체): `yris_core`(사용자 서빙 — 계정·인증정보·진행도·제재 + **작품 축 anime·season·episode 원본**) · `yris_admin`(어드민 고유 — 생성 요청·검수 이력·게시 상태·블록 구성·어드민 계정) · `yris_guide_gen`(가이드 생성 파이프라인 스테이징 + **pgvector 임베딩 = 벡터 DB**, yris-guide-generator 소유·쓰기). **크로스 DB 직접 접근은 어드민만** — `yris-admin-api`는 3개 논리 DB 전부에 직접 읽기·쓰기하고, `yris-core-api`·`yris-guide-generator`는 자기 DB만 쓴다. **서비스 간 데이터 사본·미러 테이블은 두지 않는다**(어드민이 원본에 직접 써서 작품을 온보딩). `yris_cowatch`는 1차 열거에서 제외(3차 착수 시 4번째 논리 DB). → [decisions.md](./decisions.md) D-37 / **DynamoDB**(가이드 블록·채팅 기록 — 가이드는 BE 소유·게시 승격 단일 경로, D-19; 엔진이 달라 위 3분할 **밖의 별도 스토어**) / **ElastiCache Redis**(API 레이트리밋·조회 캐싱·인증 블랙리스트·어드민 세션 — [auth.md](./auth.md)) / **Amazon MQ**(같이보기 채팅 브로커, 2차+). DynamoDB 테이블 설계는 🔴미정(D-19). 어드민의 크로스 DB 접근 수단은 **다중 DataSource + 단일 계정**(D-37 2항), `yris_core` 스키마 동기화는 **크로스 레포 계약 테스트 CI 게이트**([backend/ci.md](./backend/ci.md))로 확정 — 🔴 남은 미정은 어드민 크로스 DB **트랜잭션 경계**(D-44, 백엔드 ARCH 소관).
- **CI/CD**: 레포별로 CI를 먼저 갖추고, AI PR 리뷰와 배포가 이어진다. → [conventions.md](./conventions.md)
- **관측성**: **Datadog**(외부 SaaS) — 지표·로그·트레이스(APM)·알림 체계. 임계치 초과 시 Slack 알림. → [infrastructure.md](./infrastructure.md)(정본 — 구 D-25).

## ⚠️ 알아둘 불일치(드리프트) — 작업 전 확인

문서·회의록과 실제 코드가 다른 지점들. 작업 시 **코드를 사실로** 두되, 바뀌면 문서를 갱신한다.

- **레포 세분화·MSA(D-14·D-15·D-37)**: **물리 분리는 완료됐다**(2026-07-23 실측 — 위 레포 지도). 남은 드리프트는 **내용**이다: 백엔드 3개 레포(`yris-core-api`·`yris-admin-api`·`yris-cowatch-api`)가 전부 `yris-spring-api-template` 원본 상태(Initial commit 1개 · 베이스 패키지 `com.yris.template` · **도메인 패키지 스캐폴딩 미착수**)이고, **논리 DB 3분할(D-37)**도 미실행이다. 경로 인용은 이제 레포 폴더명 기준이다 — `backend/yris/...`는 **깨진 참조**다.
- **DB 종류**: **운영 PostgreSQL / 테스트는 계층 무관 PostgreSQL 단일 엔진(Testcontainers 공급) + Flyway 단일 `db/migration`** — 코드에는 H2·PostgreSQL 드라이버·Flyway 의존성이 실재하나 datasource·프로필·Testcontainers 미구현(H2 의존은 제거 대상 — [backend/testing.md](./backend/testing.md) 테스트 DB 절). 남은 쟁점은 스키마·ERD. → [decisions.md](./decisions.md) D-08, [dev-environment.md](./dev-environment.md)
- **LLM 모델**: 기획서·PoC 코드와 실제 구현에서 쓰는 모델이 엇갈린다. 모델 선택은 비용·품질로 아직 확정 전.
- **AI 레포 스택**: `ai/CLAUDE.md`는 "스택 미정"이고 레포는 초기화만 된 상태(코드 미생성).
- **라프텔 의존**: 기획서는 라프텔 화면 내 통합을 전제하지만, 협의 거절로 **1차는 넷플릭스 대상(사이드바 패널)**으로 전환됨. → [decisions.md](./decisions.md)

## 외부 의존 & 격리

- **Fandom 등 외부 소스**: 가이드의 원천 데이터 출처. 작품 식별·메타도 외부 소스를 기준으로 한다.
- **OTT 페이지(1차: 넷플릭스)**: 크롬 확장이 얹히는 대상. 1차에는 넷플릭스만 지원하되, OTT 의존부는 별도로 격리해 구조 변경에 대비하고 이후 다른 OTT로 확장한다. → [constraints.md](./constraints.md)
