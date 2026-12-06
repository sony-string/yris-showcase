# Spec: 가이드 페이지 — 블록 레지스트리 (FE)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-7-block-registry |
| 도메인 | FE |
| 목적 | 타입→컴포넌트 레지스트리와 표준 10종 블록 렌더러·필러 오버레이 — 가이드 본문 내용물의 개발 명세 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-7 (Approved) · ARCH-FDH-7 (**Review — 미승인 상태에서 작성**, 승급은 ARCH Approved 이후) |
| 후행 | CodeGen |
| 상태 | Draft |
| 최종 수정일 | 2026-10-11 |

> ⚠️ 선행 ARCH Review 상태 강행(위임 모드 — SPEC-FDH-7-serving 헤더와 동일 사유·동일 상한).

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `BlockContainer` + `Record<BlockType, Renderer>` 레지스트리 · 표준 10종 렌더러(`domain.md §2` — 전부 P1, SD-2) · 필러 오버레이 배지 · `blocks[].view`의 블록별 Zod 스키마(`contracts/fe-view/` 수기 번역 — `decisions.md D-36`)
- 도메인: FE
- 연결: PRD [FR-5, FR-8, FR-10, NFR-2, NFR-3] / Architecture [ARCH §3 렌더러 레지스트리, ARCH §5.1 blocks 계약, ARCH §6 LD-4]
- **이 슬라이스가 하지 않는 것**: 인물 관계도 렌더러 구현(`character-graph` — 레지스트리 슬롯만 등록) · 페이지 조립·목차(guide-shell) · 블록 데이터 생성·게이팅(파이프라인 — FE는 payload 전량 렌더)

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 레지스트리 조회 렌더  (→FR-5, ARCH §6 LD-4)
- WHEN `BlockContainer`가 `blocks[]`를 받으면, THE SYSTEM SHALL 각 블록의 `type`으로 상수 맵을 조회해 **hit만 응답 순서 그대로** 렌더한다 — 응답에 없는 블록은 애초에 화면에 없다(FR-5의 "구성 포함 블록만"은 서버 응답이 이미 보장 — FE가 구성을 재판정하지 않는다).
- IF `type`이 맵에 없으면(miss), THEN THE SYSTEM SHALL 그 블록을 **조용히 스킵하되 관측 이벤트를 1회 발행**한다(LD-4 — 무음 아님).

### 요구사항: 블록별 스키마 검증  (→FR-10, `decisions.md D-36`)
- WHEN 블록을 렌더하기 전, THE SYSTEM SHALL 그 타입의 Zod 스키마로 `view`를 파싱한다(블록별 파싱 — 셸의 응답 스키마는 `view`를 `unknown` 통과).
- IF 파싱이 실패하면, THEN THE SYSTEM SHALL 그 블록만 **숨기고 관측 이벤트를 발행**하며 나머지 블록은 정상 렌더한다 — 데이터 이상은 블록 단위 격리, 전송 실패만 페이지 단위다(NFR-3·SD-5와 같은 방향: 깨진 블록 하나가 페이지를 죽이면 안 된다).

### 요구사항: 데이터 부재 블록  (→FR-10, SD-5)
- WHILE 렌더하는 동안, THE SYSTEM SHALL 응답에 없는 블록에 대해 자리표시자·안내를 만들지 않는다 — "원래 없는 블록"과 구분 불가하게 두는 것이 계약이다(운영 관측은 화면이 아니라 서버측 몫).

### 요구사항: 필러 오버레이  (→FR-8)
- IF 블록의 `fillerOverlay`가 non-null이면, THEN THE SYSTEM SHALL 그 블록에 필러 배지·오버레이 뷰를 함께 렌더한다.
- IF `fillerOverlay`가 null·부재면, THEN THE SYSTEM SHALL 아무 필러 표식도 렌더하지 않는다 — **FE는 필러 여부를 판정하지 않는다**(N별 물질화가 이미 판정 — `ai-pipeline.md` §6.14, ARCH §5.1).

## 3. 인터페이스 상세 (Interface Detail)

**(FE)** blocks 계약 정본 = ARCH §5.1 + `yris-guide-generator/contracts/fe-view/`(JSON Schema — 필드 재서술 금지).

- **레지스트리**: `blocks/registry.ts` — `export const BLOCK_RENDERERS: Record<BlockType, BlockRenderer>` 상수 맵. `BlockRenderer = { schema: ZodType, component: ComponentType<{view, fillerOverlay}> }` — **스키마와 컴포넌트를 한 항목에 묶는다**(파싱·렌더가 같은 키로 회전, 추가 누락이 타입 오류로 잡힘).
- **컴포넌트 계약**: 렌더러는 `view`(파싱 완료 타입)와 `fillerOverlay`(nullable)만 받는다 — 회차·진행도·언어를 props로 받지 않는다(받을 이유가 생기면 설계 결함 신호 — 게이팅·언어는 상류에서 끝난 것).
- **10종 렌더러**: 표준 블록 목록·각 view 구조의 정본은 `domain.md §2` + `contracts/fe-view/`다. 배치는 **통합 파일**이다 — 렌더러 9종 = `blocks/renderers.tsx`, 스키마 9종 = `schemas/blocks/index.ts`(CodeGen 2026-07-30 개정: 렌더러가 개당 십수 줄이라 블록당 파일 1개는 파일 20개 낭비였다. 관계도만 별파일 `blocks/CharacterGraphBlock.tsx` — 소유 슬라이스가 다르다). 관계도(블록 02)는 레지스트리에 **슬롯만** — 구현·스키마는 `character-graph`.
- **관측 이벤트**: `lib/observability.ts`의 단일 함수(`reportBlockAnomaly(type, reason: 'unknown-type' | 'schema-mismatch' | 'duplicate-type')`) 경유 — 현재 구현은 구조화 `console.error`뿐이고, Datadog 배선(FDH-10)이 오면 **이 함수 내부만** 바뀐다(호출부 불변). `duplicate-type`은 §8 중복 방어의 사유다(CodeGen 2026-07-30 추가 — 기존 2종에 오배정하면 지표가 흐려진다).
- **화면 문구로 세우는 값**: 계약이 payload에 싣지 않는 라벨은 i18n 번들이 준다 — 증거/추론 보드의 4열 제목(사실·증거·추론·의심 — 열은 이 순서로 고정이고 `inference`가 빠져 와도 빈 열로 그린다) · 능력 정리의 3열 헤더(사용자·능력·설명) · 전투 기록의 항목 라벨(장소·발단·결과·영향)과 진행 상태 · 항목에 붙는 회차 표기(`seasonNumber`·`episodeNumber` → 「S1 · 10화」). 전투 기록에서 `endEp`가 null인 전투는 아직 끝나지 않은 전투라, 결과 자리에 진행 중임을 적고 영향은 세우지 않는다. 최근 타임라인의 「지금 여기」는 항목의 회차가 view의 경계 회차(`seasonId`·`episodeId`)와 같을 때 붙는다.
- **앵커**: 각 블록 래퍼에 `id={block.type}` — guide-shell의 목차가 이 앵커를 소비한다(셸↔레지스트리 계약은 이 id 규칙 하나).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

> 티어: Vitest + Testing Library. 렌더러별 정상 렌더는 케이스 1로 총괄(10종 각각의 스냅샷은 구현 테스트 — SPEC은 계약만).

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | [정상] 구성 부분집합 렌더 | 10종 중 5종만 담긴 blocks | 그 5종만, 응답 순서 그대로 렌더 · 각 래퍼에 `id={type}` 앵커 | (→FR-5) |
| 2 | [정상] 렌더러 완비 | 표준 10종 각각 최소 fixture | 전 타입 맵 hit — miss 0 (관계도는 슬롯 등록 확인까지) | (→FR-5, SD-2) |
| 3 | [miss] 미지 타입 | `type: "unknown-block"` 포함 | 그 블록 DOM 부재 · `reportBlockAnomaly('unknown-type')` 1회 · 나머지 정상 | (→ARCH §6 LD-4) |
| 4 | [파싱 실패] view 불일치 | 한 블록의 `view`가 스키마 위반 | 그 블록만 숨김 · `schema-mismatch` 이벤트 1회 · 나머지 정상 — 페이지 생존 | (→FR-10, NFR-3) |
| 5 | [부재] 자리표시자 없음 | 5종 응답 | 미포함 5종의 자리표시자·안내 DOM 부재(단언) | (→FR-10, SD-5) |
| 6 | [필러] 배지 on/off | `fillerOverlay` non-null / null | 배지·오버레이 렌더 / 필러 표식 전무 — FE 판정 코드 부재 | (→FR-8) |
| 7 | [계약] props 격리 | 렌더러 시그니처 정적 검사 | 렌더러가 view·fillerOverlay 외 props를 받지 않음(타입 단언) | (→ARCH §6 LD-4) |
| 8 | [접근성] 시맨틱 | 대표 렌더러(프로즈형·테이블형) | 제목 계층·표 시맨틱 마크업 · 키보드 초점 이동 가능 | (→NFR-2) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 엔티티: 없음 — 입력은 셸이 넘긴 `blocks[]`뿐. 렌더러는 전부 무상태(파생 UI 상태도 로컬 `useState`만 — 예: 테이블 접기).
- 상태 전이: 해당 없음.
- 트랜잭션 경계: 해당 없음 — 쓰기 없음.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **`contracts/fe-view/` JSON Schema**(yris-guide-generator 소유): Zod 수기 번역의 정본. **스키마 드리프트 검증** — 계약 예시 데이터를 fixture로 삼아 Zod 파싱이 통과하는 테스트를 두고, 계약이 바뀌면 이 테스트가 먼저 깨진다(D-36 code-first·수기 Zod의 FE측 안전망).
- **guide-shell**(FDH-117): `BlockContainer` 슬롯·앵커 id 규칙. MSW 목 데이터 공유.
- **character-graph**(FDH-119): 레지스트리 항목 1개를 그쪽이 채운다 — **이 슬라이스가 먼저 선다**(컨테이너 계약 선행, ARCH §11 순서).
- **fixture**: `contracts/fe-view/samples/`의 사본(`yris-core-web/src/mocks/block-views.ts`) — 드리프트 검증과 MSW 목이 함께 쓴다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 레지스트리 골격 — `BLOCK_RENDERERS` 맵 · `BlockContainer`(순회·파싱·miss 처리) · `reportBlockAnomaly`  (→FR-5, ARCH §6 LD-4)
- [ ] ✅ 체크포인트: 케이스 3·4·5 green (렌더러 0종 상태에서 계약 먼저)
- [ ] 2. 블록별 Zod 스키마 9종(관계도 제외) — `contracts/fe-view/` 수기 번역 + 드리프트 fixture 테스트  (→FR-10)
- [ ] 3. 렌더러 9종 — 프로즈형·테이블형 등 (`domain.md §2` 구조 기준, 블록당 파일 1)  (→FR-5·8)
- [ ] 4. 필러 오버레이 배지 컴포넌트(공통)  (→FR-8)
- [ ] ✅ 체크포인트: 케이스 1·2·6·7·8 green

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 같은 타입 블록이 응답에 2번(계약 위반 — SK 유일이라 불가하지만 방어): 뒤 항목도 그대로 렌더하되 앵커 id 중복이 생기므로 관측 이벤트 — 서버 계약 위반의 조기 신호.
- `view` 파싱 실패가 **전 블록**에서 발생(계약 대개편 미반영): 블록 전부 숨김 → 화면상 "준비 중"과 유사해진다 — 이벤트 다발이 신호이며 FE 폴백 화면은 만들지 않는다(SD-4의 준비 중은 `blocks: []`에만).
- 렌더러 내부 런타임 예외: 블록 단위 ErrorBoundary로 그 블록만 숨김 + 이벤트(파싱 통과 후 렌더 크래시 — 케이스 4와 같은 격리 수준).
- 초장문 프로즈·대형 표: 컨테이너가 `overflow` 처리 — 페이지 가로 스크롤 금지(NFR-1).
