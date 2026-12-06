# docs/templates — 문서 빈 템플릿

Yris SDD 산출물의 빈 템플릿 모음. 새 문서는 여기서 복사해 채운다.

## 목록

**PRD (제품 요구) — 결정론/AI로 분리**
- [`prd-template.md`](./prd-template.md) — 일반 PRD. 결정론 기능(단순 조회·CRUD·회차 게이팅 판정 등 — 같은 입력 → 같은 출력).
- [`ai-prd-template.md`](./ai-prd-template.md) — **AI 기능 전용 PRD.** 생성 파이프라인·검증(judge)·대화형(챗봇/Q&A)처럼 **출력이 비결정적인 기능**. 차이는 Part B(AI 명세) — 특히 **§9 Eval Plan**(허용 범위·합격 판단·평가층·회귀·모니터링).

**ARCH (아키텍처) — 통합 1개**
- [`architecture-template.md`](./architecture-template.md) — **FE/BE/AI 공통.** 한 기능의 ARCH는 여러 도메인을 걸치므로 분리하지 않고, 해당 도메인 부분만 채운다. AI 서브시스템은 §3 AI 도메인·§5 파이프라인 계약·§10 품질·평가·비용 인프라를 채우고, 아니면 "해당 없음".

**SPEC (상세 스펙) — 슬라이스 단위로 결정론/AI 분리**
- [`spec-template.md`](./spec-template.md) — 일반(결정론) 슬라이스. EARS 동작 명세 + 결정론 테스트 케이스.
- [`ai-spec-template.md`](./ai-spec-template.md) — **AI 슬라이스 전용.** 허용 범위 + Eval(합격선·평가층·회귀). PRD Part B를 구현 수준으로.

> **분리 기준 — "약속하는 계약의 형태가 바뀌면" 쪼갠다.** PRD·SPEC은 결정론(동작/테스트)↔AI(허용 범위/Eval)로 계약 형태가 갈려 2벌. ARCH는 항상 구조(컴포넌트·데이터·흐름)라 형태 불변 → 통합 1개. SPEC은 슬라이스(단일 도메인) 단위라 결정론/AI 중 하나를 고르고, ARCH는 기능 단위라 둘을 한 장에 담는다.

## 출력 위치 (채운 문서를 어디에 두는가)

| 산출물 | 위치 |
|---|---|
| 채운 PRD | `docs/story/<base>/prd.md` |
| 후행 ARCH | `docs/story/<base>/architecture.md` |
| 후행 SPEC | `docs/story/<base>/<task-key>/spec.md` (task-key = 구현 태스크 Jira 키, ARCH §11 태스크 키 열) |
| 실제 프롬프트 텍스트 · Eval셋 데이터 | `ai/` 레포 (PRD/SPEC에서 경로 참조) |

> base = 연결 스토리 티켓 키 우선(없을 때만 안정적 주제 슬러그). 스토리 폴더명은 **키만** 쓰고, 제목·에픽·문서 상태는 `docs/story/README.md` 인덱스가 담는다(SDD 스킬이 기계 유지). 문서 키·경로 규칙의 정본은 `<workspace-root>/.claude/skills/_shared/ticket-context.md`.

## 작성 규칙 · 생성 절차

빈칸 금지·참조-비복제·고도 분담·추적성·예시 복사 금지 같은 **작성 규칙과 생성 절차는 SDD 스킬 패밀리**에 있다(`<workspace-root>/.claude/skills/` — 공통 불변식은 `_shared/`, 고도별 세부는 각 스킬 폴더). 사람이 직접 채울 때도 그 규칙을 따른다.

- 템플릿별 담당 스킬: `prd-template` → `drafting-prd`(결정론) · `ai-prd-template` → `drafting-ai-prd`(AI) · `architecture-template` → `drafting-arch` · `spec-template`/`ai-spec-template` → `drafting-spec`(슬라이스별 내부 분기).
- 어느 PRD 스킬인지는 기능의 출력이 가른다: 비결정 출력(생성·judge·챗봇·RAG) → `drafting-ai-prd`, 그 외(조회·CRUD·판정 — AI 산출물 저장·조회·서빙 포함) → `drafting-prd`. 두 스킬은 0단계에서 상호 핸드오프한다.
- 채운 PRD는 `docs/story/<base>/prd.md`에 두고 헤더의 `기능 유형`·`선행/후행`을 채운다.
