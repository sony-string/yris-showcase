# 개발 컨벤션 & SDD 워크플로

"어떻게 일하는가". **컨벤션의 정본은 `docs/context`다.** 워크스페이스 공통 규칙은 이 문서에, 트랙별 세부 컨벤션은 하위 문서에 둔다(백엔드: [backend/conventions.md](./backend/conventions.md) 등 · FE: [frontend/conventions.md](./frontend/conventions.md)·[frontend/testing.md](./frontend/testing.md)·[frontend/design-system.md](./frontend/design-system.md) — 진입점은 [README.md](./README.md) 라우팅 표). 각 레포 `CLAUDE.md`의 내용이 컨벤션과 겹치는 경우 이 정본이 우선한다(`frontend/CLAUDE.md`는 FE 문서의 요약본이다).

## SDD (Spec Driven Development)

YRIS는 SDD로 개발한다. 흐름:

```
프로젝트 컨텍스트(docs/context) ─▶ PRD(docs/story/<base>/prd.md) ─▶ ARCH(docs/story/<base>/architecture.md) ─▶ SPEC(docs/story/<base>/<task-key>/spec.md) ─▶ 코드 생성(CodeGen)/구현 ─▶ 검증
```

- **순서가 곧 규칙이다.** 기능 작업을 시작하기 전 `docs/`에서 관련 스펙을 먼저 확인한다. 스펙이 없으면 스펙부터.
- **문서 우선(docs-first).** 구현이 스펙과 달라져야 한다면 **코드보다 문서를 먼저 고친다**. 스펙을 고치고 구현이 따라가게 한다.
- **버그/이슈 대응**: 스펙이 원인이면 스펙을 고쳐 다시 생성, 단순 구현 버그면 코드 수정 후 스펙과의 정합성 확인. 계층별 되돌림 규칙은 아래 [PR·리뷰·수정 사이클](#pr리뷰수정-사이클-sdd-산출물-단위).
- **블록(템플릿) 선택성**: SPEC 템플릿에서 기능에 따라 필요 없는 블록은 생략 가능(optional). 모든 블록을 억지로 채우지 않는다.
- **글로서리 우선**: 새 도메인 용어는 [glossary.md](./glossary.md)에 먼저 등록하고 코드·스펙에서 그 표기를 쓴다.
- **결정 식별자 체계**(구 D-48): 전역 결정은 `decisions.md`의 `D-n`, 스토리 스테이징 장부는 `SD-n`, **ARCH 문서 고유(로컬) 결정은 `LD-n` 접두**를 쓴다(`backend/backend-module.md`의 `AD-n` 선례 준용). 종전 `§6 D-n` 표기는 문맥 접두를 잃으면 로컬/전역이 갈리지 않아 폐지 — 식별자 자체에 접두가 있으면 인용이 접두를 잃어도 충돌하지 않는다. 전 ARCH 문서·후행 SPEC의 인용 규약이다(`.claude/skills/_shared/decision-pinning.md`에 LD-n 명문화는 메타 레포 소관 — 후속).
- **SPEC 슬라이스는 기존 Jira 태스크 키와 1:1**(구 D-57): SPEC이 티켓 단위와 1:1이어야 추적이 유지된다 — 슬라이스를 위해 신규 Jira 키를 발급하지 않고, 새 작업분은 기존 태스크에 귀속시킨다. 슬라이스 간 착수 순서 제약은 슬라이스 내부 순서로 흡수한다.

### docs 레포 구조
- `context/` — 이 문맥 문서(항상 먼저 읽음).
- `story/<base>/` — 스토리(기능) 단위 SDD 산출물. `base` = 연결 티켓 키(없으면 주제 슬러그), 폴더명은 키만.
  - PRD `story/<base>/prd.md` · ARCH `story/<base>/architecture.md` · SPEC `story/<base>/<task-key>/spec.md`(task-key = 구현 태스크 Jira 키).
  - 인덱스 `story/README.md`(기계 유지). 문서 키 규칙 정본은 `.claude/skills/_shared/ticket-context.md`.
- 코드 인용은 **워크스페이스 루트 기준 상대경로** (예: `yris-core-api/src/main/java/com/yris/...`).

### PR·리뷰·수정 사이클 (SDD 산출물 단위)

SDD 산출물을 **어느 단위로 PR을 끊고, 어떻게 리뷰·수정하는가**의 규칙. 산출물 순서(PRD → ARCH → SPEC → 코드)와 PR 경계를 정렬한다.

**PR 단위**

- **docs PR — 스토리(Story) 단위**:
  - 한 스토리의 **PRD 전부**를 작성한 뒤 1 PR.
  - 한 스토리의 **ARCH + SPEC 전부**를 작성한 뒤 1 PR.
  - (스토리당 docs PR 2번: PRD 확정 → ARCH+SPEC 확정.)
- **코드 PR(각 레포) — SPEC 단위**:
  - **SPEC 단위 CodeGen 이후** PR을 연다. **Task = SPEC = PR**.
  - PR 안의 커밋 분할은 자율(의미 단위로 자유롭게 — 아래 [커밋 메시지](#커밋-메시지) 규약만 지킨다).

**리뷰·머지**

- **최소 1명 이상의 사람 리뷰 통과 시 머지**한다(docs·코드 PR 공통). 백엔드 CI 게이트([backend/ci.md](./backend/ci.md))·AI PR 리뷰(advisory)는 이 사람 리뷰와 **별개로 병행**한다 — AI 리뷰는 참고용이라 필수 체크가 아니다.

**수정(fix) — 상위 산출물에서 되돌린다**

문서-우선 원칙(위 SDD)의 구체화. **무엇이 틀렸는지에 따라 되돌아가는 출발점이 다르되, 항상 상위 산출물을 먼저 고치고 하위가 따라간다**(코드부터 고치지 않는다).

| 무엇이 틀렸나 | 다시 만드는 산출물 | 코드 |
|---|---|---|
| **SPEC** | SPEC 재생성 | fix 내용 위주의 PR |
| **ARCH** | ARCH → SPEC 재생성 | fix 내용 위주의 PR |
| **PRD** | PRD → ARCH → SPEC 재생성(전 계층) | fix 내용 위주의 PR |

단순 구현 버그(산출물은 맞음)는 코드만 고치고 스펙과의 정합성만 확인한다(위 SDD "버그/이슈 대응").

## 네이밍 / 표기

- **줄임말 지양(트랙 공통)**: 코드 식별자·문서·용어에서 **특별한 근거가 없으면 줄임말(약어)을 쓰지 않는다**. full word를 기본으로 한다(예: `cfg`→`config`, `usr`→`user`, `btn`→`button`). 관례로 굳은 약어(`id`·`url`·`api`·`dto` 등)나 도메인에서 합의된 표기는 "특별한 근거"에 해당하니 그대로 쓴다.
- 근거를 문서로 남길 의무는 없다 — 판단이 서면 줄임말을 쓰되, 강제 문서화는 하지 않는다.

## git / 브랜치 전략

- **보호 브랜치**가 있고 직접 push는 금지한다(PR로만 반영).
- 병합 방향은 **2단**: 작업 브랜치 ─PR→ `develop`(통합) ─PR→ `main`(릴리스) ─태그→ 배포(D-13). `develop` 브랜치 생성이 선행 조건. 레포별 머지 게이트 세부는 각 레포 CI 문서 — 백엔드는 [backend/ci.md](./backend/ci.md).
  - **예외 — 배포 대상이 아닌 레포는 `develop` 불요**: `yris-docs`(문서)·`yris`(워크스페이스 meta-repo)는 빌드·배포 파이프라인이 없어 통합 스테이징이 필요 없다. 작업 브랜치 ─PR→ `main` **1단**으로만 반영한다(태그 배포 없음). 2단 규칙은 배포되는 서비스 레포에 적용된다.
- 작업은 **의미 있는 접두사를 붙인 작업 브랜치**(기능/버그/문서/테스트 등)에서 한다.
- **레포별 독립 git.** 워크스페이스 루트에서 하위 레포 코드를 커밋하지 않는다.

### 커밋 메시지
- 형식: **접두사·제목은 영어**, **본문 설명은 한국어**.
- 예시: `feat(guide): 회차 게이팅을 적용한 블록 조회 추가` 의미의 커밋 — 제목은 영어로, 본문에 한국어로 변경 배경과 의도를 적는다.

## CI / CD

- **레포별 독립 파이프라인**으로 빌드·테스트·배포가 돌아간다.
- **AI PR 리뷰**가 있으며, **테스트가 통과한 뒤에 동작**한다(불필요한 비용 방지).
- 백엔드 파이프라인 세부(잡·스텝·머지 게이트·적용 가이드)의 정본은 [backend/ci.md](./backend/ci.md).
- **`ai/` 레포 추가 머지 게이트**: 프롬프트·모델 변경 시 **누적 Eval셋 전체 재실행** — 규칙 정본은 [ai/evaluation.md](./ai/evaluation.md) §3.

### 레포별 머지 게이트 매트릭스

각 레포의 보호 브랜치에 **required status check로 무엇을 거는가**. 체크 이름 = 잡 이름이므로 잡 안의 스텝이 늘어도 이 표는 바뀌지 않는다.

| 레포 | required check | advisory (필수 체크 금지) | 사람 리뷰 | 병합 단수 | 정본 |
|---|---|---|---|---|---|
| `yris-core-api` · `yris-admin-api` · `yris-cowatch-api` | **`build-test` 잡 하나** (Spotless · Checkstyle · `test` · `integrationTest`) | `ai-review` | ≥1명 | 2단 (작업 → develop → main) | [backend/ci.md](./backend/ci.md) |
| `yris-core-web` · `yris-admin-web` | 🔴 미정 | 🔴 미정 | ≥1명 | 2단 | 🔴 FE CI 문서 미작성 |
| `yris-guide-generator` · `yris-chatbot-api` | 🔴 미정 + **누적 Eval셋 전체 재실행**(프롬프트·모델 변경 시) | 🔴 미정 | ≥1명 | 2단 | [ai/evaluation.md](./ai/evaluation.md) §3 |
| `yris-docs` · `yris`(meta) | 없음 — 빌드·배포 파이프라인이 없다 | — | ≥1명 | **1단** (작업 → main) | 이 문서 git 절 |

- **`ai-review`류를 required로 걸지 않는다** — advisory 설계라 쿼터 소진·API 장애로 실패해도 머지가 막히면 안 된다.
- **자동 체크와 사람 승인 ≥1은 별개 게이트이며 둘 다 필수**다.
- 🔴 칸은 그 레포의 CI 문서가 생길 때 채운다 — **백엔드 값을 임의로 복사하지 않는다**.

## 테스트

- **레포마다 빌드·테스트·실행 명령**이 있고, 각 레포 `CLAUDE.md`에 정리돼 있다.
- 테스트 전략은 레포별 문서가 SSOT다 — FE는 [frontend/testing.md](./frontend/testing.md)(페이지 단위 통합 우선 + **AI 작성 Playwright E2E**). 백엔드 통합 테스트는 비용·속도 때문에 단위 테스트와 분리해 운영한다.

### 유닛 테스트 이름 (트랙 공통)

이름 규칙만 여기 둔다. 프레임워크별 문법·애노테이션·필터 옵션 세부는 각 트랙 conventions.md([backend/conventions.md](./backend/conventions.md)·[frontend/conventions.md](./frontend/conventions.md)·[ai/conventions.md](./ai/conventions.md))가 소유한다.

- **단위 용어**: **suite**(케이스 묶음) — 백엔드는 테스트 클래스·`@Nested`, FE는 `describe`, AI는 테스트 모듈 파일. **case**(독립 실행되는 시나리오 하나) — 백엔드는 `@Test` 메서드, FE는 `it`, AI는 `test_` 함수. 스펙·리뷰에서 이 용어로 부른다.
- **최상위 suite 이름은 대상 유닛의 식별자를 그대로 쓴다** — 번역하지 않는다. 코드에서 grep되는 이름과 테스트가 일치해야 실패 로그에서 바로 대상을 찾는다. **중첩 suite의 사용 여부와 이름 형식은 트랙마다 다르다**(각 트랙 문서).
- **case 이름은 기대 동작 한 문장**이다. 케이스 하나 = 시나리오 하나 — 이름에 "그리고"·"및"이 들어가면 나누라는 신호다. assertion을 여럿 두는 것은 같은 시나리오를 여러 각도로 볼 때만 허용한다.
- **소프트 assert(실패를 모아 보고)는 트랙 공통 기본 금지**(구 D-65 — 백엔드 `SoftAssertions`·FE `expect.soft`): 케이스가 시나리오 하나면 첫 assert에서 멈추는 것이 정상이고, 여러 실패를 모아 보고 싶다는 충동은 대개 한 케이스에 시나리오가 여럿이라는 신호다. 정당한 용례(한 객체의 필드 여럿)도 객체 단위 비교(`usingRecursiveComparison`·`toStrictEqual` 등)로 대부분 대체된다 — 대체 불가한 이유를 리뷰에서 설명할 때만 쓴다(강제 수단 없음 — 리뷰 관행). 트랙별 세부는 각 트랙 문서.
- **case 이름의 언어는 트랙마다 다르다 — 단일 규칙이 아니다.** 백엔드·FE는 한국어 평서문('~한다' 종결), AI는 영문 스네이크케이스다. AI 트랙은 프레임워크에 별도 이름 레이어가 없어 식별자가 곧 이름이기 때문이다([ai/conventions.md](./ai/conventions.md) §6 — 구 D-60). 트랙을 옮겨 다니며 작업할 때 이 차이를 전제한다.
- **데이터 주도(파라미터라이즈드) 케이스는 행을 식별할 판별자를 이름에 반드시 넣는다.** 안 하면 같은 이름이 N개 생기거나 이름이 인자 인덱스로 붕괴해 실패한 행을 특정할 수 없다. 판별자를 어떤 수단으로 넣는지(애노테이션 속성·id 인자·문자셋 제약)는 각 트랙 문서가 정한다.
- **이름으로 CI 그룹핑·선별 실행을 하지 않는다**: 세 트랙 모두 리포트의 그룹 축은 사람이 읽는 이름이 아니라 raw 식별자다 — 그룹핑은 파일·클래스·패키지 **배치**로 푼다. CI 스텝의 선별 실행은 이름 문자열 필터가 아니라 **경로·식별자**로 지목한다. 트랙별 근거는 각 트랙 문서.

## 도구 / 협업

- **개발 보조**: Claude Code, MCP(Figma·Slack·Notion·Atlassian) 연동.
- **디자인**: Figma로 와이어프레임·프로토타입 먼저 → 팀 검토 후 개발. 시청 방해 없는 **사이드바형 UI** 원칙.
- **이슈/스프린트**: Jira(2주 단위 스프린트), 회의록·기획은 Notion.
- **상태관리(FE)**: 서버 상태와 클라이언트/UI 상태를 **분리해 관리**한다(섞지 않음). 구체 규칙은 [frontend/conventions.md](./frontend/conventions.md).
