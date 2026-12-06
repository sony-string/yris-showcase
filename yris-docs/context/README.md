# YRIS 프로젝트 컨텍스트

이 디렉토리는 **AI 에이전트(및 신규 합류자)가 YRIS를 개발하기 전에 먼저 읽는 "프로젝트 전체 문맥"** 문서 모음이다.
개별 기능의 요구사항(PRD)이나 구현 스펙(SPEC)이 아니라, 그 위에서 모든 작업이 공유해야 하는 **배경·언어·원칙·결정**을 담는다.

> 한 줄 요약: **YRIS는 "내가 본 회차까지만" 안전하게 작품 정보를 보여주는 스포일러 세이프 애니메이션 가이드이며, 같은 작품·회차를 보는 사람들과 실시간으로 함께 보는 기능을 더한다.**

## 읽는 순서

기능 작업을 시작하기 전, 최소 1~4번과 10번(제약)은 읽고 시작한다.

| # | 문서 | 무엇을 담나 | 언제 보나 |
|---|---|---|---|
| 1 | [product.md](./product.md) | 무엇을·왜 만드는가 (문제, 두 축, 사용자, 시장, 차별점) | 항상 |
| 2 | [glossary.md](./glossary.md) | 팀이 합의한 용어(유비쿼터스 언어) | 항상 (용어 헷갈릴 때 수시로) |
| 3 | [domain.md](./domain.md) | 도메인 모델·핵심 개념·**회차 게이팅 불변식**·가이드 10블록 | 도메인/데이터/API 작업 시 |
| 4 | [architecture.md](./architecture.md) | 레포 구성·기술 스택·데이터 흐름·**AI는 생성 시점에만** 원칙 | 구조/통합 작업 시 |
| 5 | [data-model.md](./data-model.md) | 전역 데이터 모델 스냅샷 — 논리 DB 지도·테이블·ERD·as-of-N 질의 패턴 | 도메인/데이터/API 작업 시 |
| 6 | [ai/ai-pipeline.md](./ai/ai-pipeline.md) | 가이드 생성 파이프라인(수집→추출→정합→가공→물질화·게시)·챗봇/회차추론·다층 스포일러 방어·**AI 파이프라인 PRD 입력 브리프** | AI 작업 시 |
| 7 | [conventions.md](./conventions.md) | SDD 워크플로·git/브랜치/커밋·CI/CD·테스트 | 코드 쓰기 직전 |
| 8 | [roadmap.md](./roadmap.md) | 마일스톤·스프린트·출시 범위·**현재 위치** | 우선순위 판단 시 |
| 9 | [decisions.md](./decisions.md) | 주요 의사결정과 근거 (번복 금지·재논쟁 방지). 스토리 작업의 신규 결정(🟢/🔴 2분법)은 `story/<base>/decision.md` 스테이징 → `/merge-decisions`로 반영 | 설계 선택 시 |
| 10 | [constraints.md](./constraints.md) | 절대 어기면 안 되는 하드 제약·리스크 | 항상 (특히 가이드/채팅) |
| 11 | [backend/backend-module.md](./backend/backend-module.md) | 백엔드 구조 표준(단일 모듈·도메인 패키지 레이어드·ArchUnit 규칙 — 구조 8종 + 테스트 스타일 2종)·DB-per-service 데이터 소유 전략 | 백엔드 구조/스캐폴딩 작업 시 |
| 12 | [backend/conventions.md](./backend/conventions.md) | BE 코딩 컨벤션 — 구조 원칙 요약·Flyway·soft delete·**유닛 테스트 이름(`@DisplayName`)·assert(AssertJ)** (확정/제안 구분) | 백엔드 코드 쓰기 직전 |
| 13 | [backend/api.md](./backend/api.md) | 동적 API 와이어 계약 규칙 (FE↔BE — **프론트 작업도 읽음**) | API 설계·소비 시 |
| 14 | [backend/dto.md](./backend/dto.md) | DTO 선언·명명·변환 위치·검증 배치 규약 | 백엔드 API 구현 시 |
| 15 | [backend/testing.md](./backend/testing.md) | BE 테스트 계층(4계층 기준)·테스트 DB(단위·슬라이스 H2 / 통합 PostgreSQL) | 백엔드 테스트 작성 시 |
| 16 | [backend/observability.md](./backend/observability.md) | BE 계측 표준 — 로그 스키마·traceId·메트릭 명명·레벨·마스킹 (확정) | 계측·운영 작업 시 |
| 17 | [backend/ci.md](./backend/ci.md) | BE CI 전략(잡·스텝·계층↔태스크 매핑·머지 게이트) + 워크플로 적용 가이드 | CI·머지 게이트 작업 시 |
| 18 | [infrastructure.md](./infrastructure.md) | AWS 배포 토폴로지(다이어그램)·페이즈별 도입·비용 | 인프라/배포/CI-CD 작업 시 |
| 19 | [auth.md](./auth.md) | 유저·어드민 인증 — JWT·토큰 저장/블랙리스트·OAuth·인증 분리 | 인증/로그인 작업 시 |
| 20 | [frontend/conventions.md](./frontend/conventions.md) | FE 코딩·상태관리 컨벤션·**유닛 테스트 이름(`describe`/`it`)** | FE 코드 쓰기 직전 |
| 21 | [frontend/testing.md](./frontend/testing.md) | FE 테스트 전략 (Vitest·Testing Library·MSW + AI 작성 Playwright E2E)·**assert 매처 표준** | FE 테스트 작성 시 |
| 22 | [frontend/design-system.md](./frontend/design-system.md) | **Astryx** 디자인 시스템·Tailwind 브리지·라이트/다크·경기천년제목체·접근성 | FE UI/디자인 작업 시 |
| 23 | [dev-environment.md](./dev-environment.md) | 로컬 개발환경 — DB 방언·컨테이너·프로필·툴체인 (실측/확정/제안 구분) | 로컬 셋업·DB/환경 작업 시 |
| 24 | [backend/cross-database.md](./backend/cross-database.md) | **`yris-admin-api` 한정** 크로스 DB 규범 — 다중 DataSource 배선·트랜잭션 경계·접근 수단·스키마 계약·테스트/CI 배선·강제 장치 | 어드민 서버가 `yris_core`·`yris_guide_gen`을 건드리는 작업 시 |
| 25 | [cowatch/interface-contract.html](./cowatch/interface-contract.html) | **같이보기 공통 인터페이스 계약**(FDH-220 산출물) — A(방·접속·권한)가 B·C에 내주는 REST·STOMP·서버 안 이벤트·자바 인터페이스 계약, B·C 접점, 예시 데이터, 대체 구현. HTML 한 장이라 브라우저로 연다(GitHub는 소스만 보여줌). 수정은 각자 PR | 같이보기(4차) 기능 작업 시 |

> **AI 레포 전용 심화 문서는 [ai/](./ai/) 하위에 있다**(표에는 대표 문서만 등재): [ai/conventions.md](./ai/conventions.md)(LLM 호출·프롬프트·관측 규약, AI 코드 쓰기 직전) · [ai/testing.md](./ai/testing.md)(결정적 테스트 전략) · [ai/evaluation.md](./ai/evaluation.md)(Eval셋·회귀 게이트·골든셋 — AI PRD §9가 참조하는 전역 방법론) · [ai/embedding.md](./ai/embedding.md)(임베딩 코퍼스 정리 — 무엇을 벡터화해 뒀고 어떻게 소비하는가, 챗봇 개발 착수 시).

## AI 에이전트가 이 문서를 쓰는 법

- **yris-docs가 프로젝트의 단일 진실 원천(SOT, Source of Truth)이다.** 제품·도메인·아키텍처·컨벤션·의사결정·스펙의 **정본은 이 `context/`와 `story/<base>/`(PRD·ARCH·SPEC)**다 — 코드·기획서·Jira 티켓·회의 메모는 이 문서를 구현·보조하는 산출물이고, 이들과 어긋날 때 "무엇이 옳은가"의 권위는 문서가 갖는다. 다른 산출물과 어긋나면 **문서를 먼저 고치고 나머지를 맞춘다**(docs-first — [conventions.md](./conventions.md) §SDD).
- **이 문서들은 "현재 합의된 사실"이다.** 코드와 충돌하면, 둘 중 무엇이 최신인지 판단하고(보통 코드가 사실), 어긋난 쪽을 고치되 **문서를 먼저 갱신**한다 (SDD 원칙, [conventions.md](./conventions.md) 참고).
- **기획서(`2026년도 ... 기획서 합본.docx`)는 초기 스냅샷이다.** 이후 회의에서 바뀐 것이 많다 — 대표적으로 **라프텔 API 거절 → 1차는 넷플릭스 대상**, **가이드 우선(같이보기 후순위)**. 기획서와 이 컨텍스트가 다르면 **이 컨텍스트(+회의록)가 최신**이다. → [decisions.md](./decisions.md)
- **절대 위반 금지 1순위: 스포일러 누출.** "현재 회차 이후 정보가 새어 나가면 치명적"이라는 불변식이 거의 모든 기능에 걸린다. 읽기 API 하나라도 이걸 어기면 제품이 무너진다. → [domain.md](./domain.md), [constraints.md](./constraints.md)

## 이 컨텍스트의 출처

- `2026년도 AI·SW마에스트로 제17기 프로젝트 기획서 합본.docx` (기획서, 초기 스냅샷)
- Notion 팀 회의록·멘토링·스프린트 계획·엣지케이스·기능 리스트 (진행 중 의사결정의 최신 출처)
- 형제 레포 코드: `backend/`, `frontend/`, `ai/`

문서 자체가 오래됐다고 느껴지면, 고치고 근거(회의록/커밋)를 함께 남긴다.
