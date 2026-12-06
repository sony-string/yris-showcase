# Spec: 가이드 페이지 — 진행도 선언 버튼 (FE)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-7-progress-declaration |
| 도메인 | FE |
| 목적 | "여기까지 봤어요!" 진행도 선언 버튼 — FDH-28 계약 소비의 개발 명세. 전역이 이 화면에 배정한 유일한 쓰기 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-7 (Approved) · ARCH-FDH-7 (**Review — 미승인 상태에서 작성**, 승급은 ARCH Approved 이후) |
| 후행 | CodeGen |
| 상태 | Draft |
| 최종 수정일 | 2026-07-29 |

> ⚠️ 선행 ARCH Review 상태 강행(위임 모드 — SPEC-FDH-7-serving 헤더와 동일 사유·동일 상한).

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: 선언 버튼 컴포넌트 · 로그인 시 `PUT /v1/users/me/progress/{animeId}` 호출(인증 래퍼 경유) · 비로그인 시 로컬 어댑터 기록 · 완료/오류 안내 · 선언 mutation의 네트워크 3종 세트
- 도메인: FE
- 연결: PRD [FR-14, US-2b] / Architecture [ARCH §5.2 소비 계약, ARCH §6 LD-8] / 스토리 장부 [SD-6(회차 변경 ≠ 진행도 쓰기)]
- **이 슬라이스가 하지 않는 것**: 진행도 저장·병합·API(FDH-28 소유 — 구현 완료분 소비) · 진행도 표시(두지 않는다 — `decisions.md D-31`) · 회차 변경 트리거(guide-shell — 그 경로는 진행도를 안 건드린다)

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 선언 — 단일 형태 버튼  (→FR-14)
- WHEN 가이드 페이지에서 선언 버튼을 렌더하면, THE SYSTEM SHALL **진행도 상태와 무관한 단일 형태**로 표시한다 — 현재 진행도를 조회·표시·비교하지 않는다(`decisions.md D-31`, ARCH §6 LD-8. 이 슬라이스는 진행도 **읽기 0**이다).
- WHEN 로그인 사용자가 버튼을 누르면, THE SYSTEM SHALL 보고 있는 회차의 튜플로 `PUT /v1/users/me/progress/{animeId}`를 인증 래퍼 경유로 호출하고, 성공 시 완료 안내를 낸다(요청·응답 계약 정본 = `ARCH-FDH-28 §5` — 재서술하지 않는다).
- WHEN 하향 선언이면(현재 진행도보다 낮은 회차), THE SYSTEM SHALL 경고·확인 없이 그대로 보낸다 — 마지막 선언 우선·하향 허용은 서버 파생 규칙이고(`decisions.md D-31`) FE는 비교할 진행도 자체를 모른다.
- WHILE 요청이 진행 중이면, THE SYSTEM SHALL 버튼을 로딩·비활성으로 두어 중복 제출을 막는다(연타 대비 — 서버는 이벤트 로그라 중복도 무해하지만 FE가 소음을 만들 이유가 없다).

### 요구사항: 비로그인 — 로컬 저장  (→FR-14)
- WHEN 비로그인 사용자가 버튼을 누르면, THE SYSTEM SHALL **서버 통신 없이** 로컬 어댑터(`yris.readingHistory` — FDH-28 소유 모듈)의 진행도 축을 갱신하고 같은 완료 안내를 낸다 — 두 경로의 의미론이 같다(ARCH-FDH-28 §5. 로그인 시 서버 병합은 FDH-28 동기화 몫).

### 요구사항: 실패 처리  (→FR-14)
- IF 서버가 4xx·5xx로 실패하면(래퍼의 401 refresh 1회 재시도 포함 후), THEN THE SYSTEM SHALL 완료 안내 대신 **오류 안내 + 재시도 가능 상태**로 되돌린다 — 선언 실패는 열람에 영향을 주지 않는다(페이지·블록은 그대로).
- IF 422 `episode-not-found`가 오면(축 어긋남 — ARCH-FDH-28 §6 D-5), THEN THE SYSTEM SHALL 일반 오류 안내와 동일 취급한다 — FE가 사유별 문구를 나누지 않는다(발생 자체가 서버 축 드리프트 신호라 관측 이벤트만 추가 발행).

## 3. 인터페이스 상세 (Interface Detail)

**(FE)** 소비 계약 정본 = `ARCH-FDH-28 §5`(엔드포인트·바디·오류) · 로컬 어댑터 = FDH-28 소유 모듈. 이 SPEC은 소비 지점의 구현 수준만 더한다.

- **파일 배치**: `api/progress.ts`(mutation — FDH-106이 이미 만든 것이 있으면 **재사용**, 신규 발명 금지 · 착수 시 실측) · `components/ProgressDeclareButton.tsx` · MSW 핸들러.
- **컴포넌트 계약**: `ProgressDeclareButton({ animeId, seasonNumber, episodeNumber })` — 보고 있는 회차는 라우트 파라미터에서 온다(응답 아님 — 요청 경계가 곧 선언 대상). 진행도 관련 props 없음(케이스 7이 단언).
- **⚠️ 상태코드 드리프트(착수 시 확인)**: `backend/api.md`는 "성공 200 통일"인데 실측 `ProgressController`는 **`204 No Content`**를 낸다(ARCH §5.2 · 열린 사항 — 소유는 백엔드 공통). 이 슬라이스의 mutation은 **2xx 전체를 성공으로 취급하고 바디를 읽지 않는다** — 어느 쪽으로 정리돼도 FE 코드가 안 바뀌는 형태로 흡수한다(규약 논쟁을 FE가 선점하지 않는다).
- **완료·오류 안내**: 인라인 상태 메시지(버튼 인접) — 모달·토스트 인프라를 새로 만들지 않는다(공통 토스트가 생기면 그때 교체). 문구는 i18n 번들 키로 — **ko 정본 확정(CodeGen 2026-07-30)**:

  | 키 | ko | en |
  |---|---|---|
  | `guide.progress.declare` | 여기까지 봤어요! | I've watched up to here! |
  | `guide.progress.success` | 진행도를 저장했어요. | Progress saved. |
  | `guide.progress.error` | 저장하지 못했어요. 다시 시도해 주세요. | Couldn't save. Please try again. |
  | `guide.progress.regionLabel` | 진행도 선언 | Progress declaration |
- **낙관적 업데이트 없음**(ARCH §5.1 FE 소비 관점) — 응답 대기 후 안내. 무효화할 쿼리도 없다(진행도를 화면 어디서도 안 읽는다 — 가이드 조회 캐시는 진행도와 무관).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

> 티어: Vitest + Testing Library + MSW.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | [정상] 로그인 선언 | (2,5) 페이지에서 클릭 | `PUT /v1/users/me/progress/42` 1회(래퍼 경유·튜플 바디) · 완료 안내 | (→FR-14) |
| 2 | [정상] 204/200 양쪽 성공 | MSW가 204 / 200 반환(각각) | 둘 다 완료 안내 — 바디 비의존 | (→FR-14, ARCH §5.2 드리프트) |
| 3 | [하향] 경고 없음 | 진행도보다 낮은 회차에서 클릭 | 확인 다이얼로그 없이 그대로 전송 | (→FR-14, `decisions.md D-31`) |
| 4 | [비로그인] 로컬만 | 비로그인 클릭 | **네트워크 요청 0** · 로컬 어댑터 진행도 갱신 1회 · 완료 안내 | (→FR-14, `decisions.md D-18`) |
| 5 | [실패] 5xx·재시도 | MSW 500 | 오류 안내 · 버튼 재활성 · 페이지·블록 무영향 · 재클릭 재시도 | (→FR-14, NFR-3 방향) |
| 6 | [실패] 422 축 어긋남 | MSW 422 `episode-not-found` | 일반 오류 안내 + 관측 이벤트 1회 | (→FR-14) |
| 7 | [격리] 진행도 읽기 0 | 컴포넌트 정적·동작 검사 | 진행도 조회 호출·표시 요소 부재 — props에도 진행도 없음 | (→ARCH §6 LD-8, `decisions.md D-31`) |
| 8 | [중복 방지] 연타 | 진행 중 더블클릭 | 요청 1회 · 로딩 중 비활성 | (→FR-14) |
| 9 | [멱등 소비] 같은 회차 재선언 | 완료 후 다시 클릭 | 정상 재전송·완료 안내(서버 이벤트 로그 — FE 차단 없음) | (→FR-14) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 엔티티: 없음 — 쓰기는 전부 FDH-28 소유 저장소(서버 `guide_progress` · 로컬 `yris.readingHistory`)로 위임. 이 슬라이스의 상태 = mutation 상태(idle·pending·success·error — TanStack `useMutation`)뿐.
- 상태 전이: `idle → pending → success(완료 안내) | error(오류 안내·재시도)` — 안내는 다음 선언 시작 시 리셋.
- 트랜잭션 경계: 해당 없음(단건 PUT — 멱등 소비, ARCH-FDH-28 §5 "PUT · 멱등").

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **FDH-28 구현 완료분**: `PUT /v1/users/me/progress/{animeId}`(FDH-104) · 인증 fetch 래퍼(`lib/api-client.ts` — 401 refresh 1회 규칙 포함) · 로컬 어댑터 · i18n. **FE 4슬라이스 중 유일하게 FDH-28 계약 종속**(그래서 따로 뗐다 — ARCH §6 LD-13).
- **FDH-106(progress-fe)**: 선언 mutation·문구가 이미 존재할 수 있다 — **착수 시 실측 후 재사용 우선**(같은 계약의 mutation을 두 벌 만들지 않는다).
- **guide-shell**(FDH-117): 버튼 배치 슬롯·라우트 파라미터 전달.
- 붙는 화면 밖 의존 없음 — serving(FDH-116) 계약과 무관(가이드 조회 응답을 읽지 않는다).

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 착수 실측 — FDH-106의 기존 mutation·문구·어댑터 표면 확인(재사용 판정)  (→§6)
- [ ] 2. 선언 mutation 3종 세트(스키마 최소 — 2xx 성공·바디 비의존) + MSW(200·204·422·500)  (→FR-14)
- [ ] 3. `ProgressDeclareButton` — 로그인/비로그인 분기 · 로딩·완료·오류 상태  (→FR-14)
- [ ] ✅ 체크포인트: 케이스 1~9 green
- [ ] 4. guide-shell 슬롯에 장착 + 문구 표(ko 정본) 확정  (→FR-14)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 선언 직후 페이저로 회차 이동: 진행 중 mutation은 취소하지 않는다(선언은 회차 귀속 — 이동과 독립). 안내는 페이지 전환으로 자연 소멸.
- "준비 중" 화면에서도 버튼 노출 — 게시본 유무와 선언은 무관(그 회차를 봤다는 선언은 가이드 준비 여부와 별개. 헤더·페이저가 사는 화면이면 버튼도 산다).
- refresh 실패로 최종 401: 오류 안내 — 세션 처리(재로그인 유도)는 래퍼·auth 소관이라 이 컴포넌트는 안내만.
- 비로그인 → 로그인 전환 후 로컬 선언분: 서버 병합은 FDH-28 동기화 흐름 소관 — 이 슬라이스 무관여.
