# Spec: 가이드 페이지 — 셸 (FE)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-7-guide-shell |
| 도메인 | FE |
| 목적 | 가이드 라우트·URL 스킴·착지 리다이렉트·헤더·목차·페이저·"준비 중"·챗봇 목업 — 페이지 껍데기와 진입 계약의 개발 명세 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-7 (Approved) · ARCH-FDH-7 (**Review — 미승인 상태에서 작성**, 승급은 ARCH Approved 이후) |
| 후행 | CodeGen |
| 상태 | Draft |
| 최종 수정일 | 2026-10-20 |

> ⚠️ 선행 ARCH Review 상태 강행(위임 모드 — SPEC-FDH-7-serving 헤더와 동일 사유·동일 상한).

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: 라우트 2개(`/anime/$animeId/guide/$season/$episode` 정규형 · `/anime/$animeId/guide` 착지 리다이렉트) · 작품 헤더(장르 chip 포함 — SD-12) · 비로그인 안내 배너 · 스크롤 로그인 창 배선(`FDH-28 SD-1`) · 블록 목차(앵커) · 회차 페이저 · "준비 중" 화면 · 챗봇 진입 목업 · 가이드 조회의 네트워크 경계 3종 세트(Zod 스키마 → `queryOptions` → MSW 핸들러)
- 도메인: FE
- 연결: PRD [FR-3, FR-4, FR-6, FR-9, FR-12, NFR-1, NFR-3] / Architecture [ARCH §3 FE 구조, ARCH §5.0 인바운드 계약, ARCH §5.1 조회 계약·(FE) 소비 관점, ARCH §6 LD-2·LD-3·LD-6·LD-8·LD-9] / FDH-28 [SD-1 스크롤 로그인 창]
- **이 슬라이스가 하지 않는 것**: 블록 렌더러·레지스트리(`block-registry` — 이 셸은 `BlockContainer` 슬롯만 배치) · 진행도 선언 버튼(`progress-declaration` — 헤더 하단 슬롯만) · 회차 선택 모달 구현(FDH-100 소유 — 트리거만) · 언어 전환 컨트롤(공통 헤더 FDH-26 소유 — FR-13 문면) · 로그인 창·로그인 복귀 기록 구현(FDH-28 소유 — 이 셸은 회차 화면에서 창을 여는 배선만)

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 정규형 라우트·조회 배선  (→FR-6, ARCH §6 LD-2)
- WHEN `/anime/$animeId/guide/$season/$episode`에 진입하면, THE SYSTEM SHALL 라우트 `loader`에서 `ensureQueryData(guideQueryOptions)`로 프리페치하고 페이지는 `useSuspenseQuery`로 읽는다(`frontend/conventions.md` §6 표준 흐름).
- WHEN 링크가 이 라우트를 미리 받으면(라우터 `defaultPreload: 'intent'` — 마우스를 올리거나 손가락이 닿을 때), THE SYSTEM SHALL 라우트 옵션 `preload: false`로 `loader`를 건너뛰어 가이드를 조회하지 않는다 — 로그인 사용자의 가이드 조회는 서버가 최근 조회로 기록하므로(SPEC-FDH-7-serving 「최근 조회 부수효과」), 미리 받기만으로 들어가지 않은 회차가 다음 착지 회차가 된다.
- WHEN 조회를 구성하면, THE SYSTEM SHALL 쿼리 키를 **`['guide', lang, animeId, season, episode]`**로 두고(`lang` 첫 가변 세그먼트 — 전역 규칙) `?lang=`은 i18n 인스턴스의 현재 언어에서 취한다(URL에 언어 세그먼트 없음 — LD-2).
- IF 조회가 실패하면(4xx·5xx·Zod 파싱 실패), THEN THE SYSTEM SHALL 라우트 `errorComponent`가 본문 영역에 오류·재시도를 렌더하고 **공통 셸(`__root`)은 생존**한다(NFR-3 — 전송 실패 격리 단위 = 페이지).

### 요구사항: 착지 리다이렉트  (→FR-6, ARCH §6 LD-9)
- WHEN `/anime/$animeId/guide`(회차 미지정)에 진입하면, THE SYSTEM SHALL **최근 조회 → 없으면 진행도 → 둘 다 없으면 1화(시즌 1·1화)** 순으로 착지 회차를 판정하고 정규형으로 `redirect`한다.
- WHEN 착지 입력을 읽으면, THE SYSTEM SHALL 로그인 시 `GET /v1/users/me/reading-history`의 그 작품 `landing`을(ARCH §5.2), 비로그인 시 로컬 어댑터(`yris.readingHistory` — FDH-28 소유 모듈)를 쓴다 — **판정 규칙을 이 슬라이스가 재구현하지 않는다**(서버 `landing`이 이미 "최근 조회 → 진행도 폴백"을 조립한다 · 로컬은 어댑터가 같은 모양을 준다).
- IF 착지 입력 조회가 실패하면, THEN THE SYSTEM SHALL 1화로 착지한다(착지는 편의 기능 — 실패가 열람을 막지 않는다, NFR-4와 같은 방향).

### 요구사항: 작품 헤더  (→FR-3)
- WHEN 200 응답을 렌더하면, THE SYSTEM SHALL 헤더에 제목·커버·총 화수·회차 제목(nullable — 없으면 그 줄 생략)·**장르 chip**(`genreCode` non-null일 때 — 표시명은 FE i18n 번들 키 `genre.<code>`, `null`·미지 코드(번들 키 miss)는 chip 생략 — SD-12)을 표시한다.
- WHILE 헤더를 렌더하는 동안, THE SYSTEM SHALL **현재 진행도를 표시하는 요소를 두지 않고**(`decisions.md D-31` — ARCH §6 LD-8) **완결 여부도 표시하지 않는다**(PRD R-7 — 1차 미노출).

### 요구사항: 비로그인 안내 배너  (→FR-6, `domain.md §0`)
- WHILE 비로그인 상태인 동안, THE SYSTEM SHALL 헤더 하단에 안내 배너를 노출한다 — 구성 = 안내 문구 + 로그인 이동 + **회차 직접 고르기**(회차 선택 모달 트리거 재사용 — 결합면은 같은 URL 하나, ARCH §6 LD-3). 로그인 상태에선 렌더하지 않는다.
- **문구는 이 SPEC이 정의하지 않는다**(i18n 번들 몫 — 2026-07-30 사용자 확정. 시안 node 607-2 "게이팅 배너 · 비로그인"의 카피가 초안이다). 배너는 안내일 뿐 게이팅 장치가 아니다 — 비로그인도 모든 회차를 직접 고를 수 있다(`decisions.md D-40` 조회 축 독립 · 1화는 착지 하한일 뿐).

### 요구사항: 스크롤 로그인 창  (→`FDH-28 SD-1`, `decisions.md D-18`)
- WHILE 비로그인 상태인 동안, WHEN 사용자 입력(휠·터치·키·클릭) 뒤의 스크롤이 진행률 **35%**(`scrollY ÷ (scrollHeight − innerHeight)` — 맨 위 0·끝 1)에 닿으면, THE SYSTEM SHALL 가이드 문구의 로그인 창(맥락 `guide`)을 띄우고 그 회차 주소로 로그인 복귀 기록을 남긴다. 회차 화면마다 한 번이며, 다른 회차로 옮기면 다시 본다. 로그인 상태에선 띄우지 않는다.
- IF 입력 없이 옮겨진 스크롤(뒤로 가기 스크롤 복원)이거나, 다른 모달이 떠 있는 동안의 스크롤이거나, 그 모달이 닫히며 원래 자리로 되돌린 첫 스크롤이면, THEN THE SYSTEM SHALL 진행률을 세지 않는다. 동의·오류 착지 모달(`?auth=`)이 떠 있어도, 내릴 거리가 없는 페이지에서도 띄우지 않는다.
- WHEN 창을 로그인 없이 닫으면, THE SYSTEM SHALL 복귀 기록을 지우고 그 회차에서는 다시 띄우지 않는다. 창이 떠 있는 채 회차를 떠나면 창을 닫는다(복귀 기록도 지운다).
- 창은 닫을 수 있는 안내일 뿐 열람을 막지 않는다(`decisions.md D-18`). 위 배너 규칙은 그대로다. 로그인 창·복귀 기록·문구는 FDH-28 소유이고, 이 셸은 회차 화면에서 창을 여는 배선만 한다.

### 요구사항: 회차 변경 — 모달 트리거·페이저  (→FR-4·FR-6)
- WHEN 헤더의 회차 변경 트리거를 누르면, THE SYSTEM SHALL 회차 선택 모달(FDH-100)을 열고, 선택 결과를 **정규형 URL로의 `navigate` 하나**로 받는다(결합면 = URL — ARCH §6 LD-3). 모달 미완성 동안은 트리거를 숨긴다(페이저가 회차 이동을 대신한다 — 하드 게이트 아님).
- WHEN 페이저를 렌더하면, THE SYSTEM SHALL 응답의 `prev`·`next`로 이전/다음 회차 `<Link>`(회차 번호 + `title` — `title`이 `null`이면 번호만, 2026-07-30 계약 확장)를 만들고, `null`이면 그 방향 버튼을 비활성화한다. **이동 상한은 진행도가 아니다** — 미게시 회차로도 이동되며 도착지가 "준비 중"을 낸다(`decisions.md D-40`, SD-4).

### 요구사항: 준비 중  (→FR-9, SD-4)
- IF 200 응답의 `blocks`가 빈 배열이면, THEN THE SYSTEM SHALL 본문에 "준비 중" 안내 화면을 렌더한다 — 헤더·페이저는 정상 유지(다른 회차로 이동 가능), 자동 폴백 없음.

### 요구사항: 챗봇 진입 목업  (→FR-12)
- WHEN 페이지를 렌더하면, THE SYSTEM SHALL 챗봇 진입부를 "준비 중" 정적 목업으로 노출하고 어떤 대화 기능·네트워크 호출도 하지 않는다(`decisions.md D-01`).

## 3. 인터페이스 상세 (Interface Detail)

**(FE)** 계약 정본은 ARCH §5.0(URL)·§5.1(응답 스키마)이다 — 여기엔 FE 구현 수준만 더한다.

- **파일 배치**: `routes/anime.$animeId.guide.index.tsx`(착지 리다이렉트 — `beforeLoad`에서 판정·`redirect`. **index 라우트가 필수**다 — ARCH §3의 `anime.$animeId.guide.tsx`는 dot-네이밍 규칙상 `$season.$episode`의 **부모 레이아웃**이 되어 그 `beforeLoad`가 자식 매치에도 돌고 무한 리다이렉트가 난다. CodeGen 2026-07-30 실측 정정) · `routes/anime.$animeId.guide.$season.$episode.tsx`(페이지 — 조합만) · `api/guide.ts`(fetch + `guideQueryOptions`) · `schemas/guide.ts`(Zod) · `mocks/handlers.ts`에 핸들러 추가 · `hooks/use-guide-scroll-login.ts`(스크롤 로그인 창 — 페이지가 회차 키로 호출).
- **Zod 스키마**: ARCH §5.1 응답을 수기 번역 — 회차 필드는 **`seasonNumber`·`episodeNumber`**(2026-07-29 ARCH 개정), `episode.title`·`anime.genreCode`·`prev`/`next`의 `title`은 `.nullable()`(장르 chip = SD-12 · 페이저 제목 = 2026-07-30 계약 확장), `blocks[].view`·`fillerOverlay`는 **`z.unknown()` 통과**(블록별 파싱은 `block-registry` 소유 — 셸이 블록 내용을 알면 경계 침식).
- **경로 파라미터 검증**: `$season`·`$episode`는 양의 정수 검증(Zod) 후 위반 시 404 화면(서버에 안 보낸다 — 형식 위반 URL은 존재하지 않는 페이지 취급). **판정 위치는 `beforeLoad`의 `throw notFound()`**다 — `params.parse`에서 던지면 라우터가 매치 오류(errorComponent)로 다뤄 404가 아니라 오류 화면이 뜬다(CodeGen 2026-07-30 정정 · `params.parse`는 `Number` 변환만).
- **컴포넌트 계약**: 페이지는 조합만(§4 규칙) — `GuideHeader`(anime·episode props) · `BlockToc`(blocks의 type 목록 → 앵커) · `BlockContainer`(blocks 전달 — 구현은 `block-registry`) · `EpisodePager`(prev/next) · `ChatbotTeaser`(정적) · `AnonymousNoticeBanner`(비로그인 전용 — 문구는 i18n 번들, 회차 직접 고르기 = 모달 트리거 공유) · 선언 버튼 슬롯(`progress-declaration`).
- **로딩 표현**: 라우터 레벨 pending — `defaultPendingComponent`가 전역 미설정이면 이 스토리가 추가한다(`frontend/conventions.md` §6 "첫 페이지 스토리에서 추가"). 섹션별 스켈레톤은 `[미정 — 디자인 선행]`(ARCH 열린 사항) — 도입 확정 전까지 라우터 pending이 유일한 로딩 표현이다.
- **상태**: 서버 데이터는 전부 TanStack Query — Zustand·useState 복사 금지. 이 슬라이스의 클라이언트 상태는 모달 열림 하나뿐이며 컴포넌트 로컬 `useState`로 둔다(전역 스토어 불요). 로그인 창 열림은 FDH-28 로그인 창 스토어 몫이다 — 스크롤 로그인 창은 그 스토어로 연다(`FDH-28 SD-1`).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

> 티어: Vitest + Testing Library + MSW(`frontend/conventions.md` §10). C-1 연결 케이스(5·6)는 회귀 제외 불가. 케이스 18~25는 `yris-core-web/src/routes/guide-scroll-login.test.tsx`, 26은 `yris-core-web/e2e/guide-scroll-login.spec.ts`의 테스트 이름이다.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | [정상] 페이지 조립 | MSW 5블록 응답 | 헤더(제목·커버·총 화수·회차 제목)·목차·컨테이너·페이저·챗봇 목업 렌더 | (→FR-3·6·12) |
| 2 | [헤더] 진행도 요소 부재 | 로그인 상태로 렌더 | 진행도를 나타내는 DOM 요소가 **존재하지 않음**(단언) | (→FR-3, `decisions.md D-31`) |
| 3 | [헤더] 완결 여부 부재 | 정상 렌더 | 완결 여부 표시 요소 부재(단언) · 응답 스키마에 해당 필드 없음 | (→FR-3, PRD R-7) |
| 4 | [헤더] 회차 제목 null | `episode.title: null` 응답 | 제목 줄 생략 · 나머지 정상 | (→FR-3, ARCH §6 LD-14) |
| 5 | [착지] 3분기 | reading-history의 `landing` 있음 / 진행도만 / 없음 | 각각 최근 조회 회차 / 진행도 회차 / 1화로 `redirect` | (→FR-6, ARCH §6 LD-9, C-1) |
| 6 | [착지] 비로그인 | 로컬 어댑터에 이력 있음/없음 | 이력 회차 / 1화 — **서버 착지 조회 0회** | (→FR-6, `decisions.md D-18`) |
| 7 | [착지] 입력 실패 | reading-history 5xx | 1화 착지(열람 비차단) | (→FR-6, NFR-4) |
| 8 | [페이저] 경계·미게시 | `prev: null` / `next`가 미게시 회차 | prev 비활성 / next 이동 → 도착지 "준비 중" | (→FR-6, SD-4, `decisions.md D-40`) |
| 9 | [준비 중] | `blocks: []` 응답 | 안내 화면 + 헤더·페이저 생존 · 폴백 리다이렉트 없음 | (→FR-9, SD-4) |
| 10 | [오류 격리] | 404 / 500 / Zod 불일치 응답 | 본문 오류·재시도 렌더 · `__root` 셸 생존 | (→NFR-3, ARCH §6 LD-1) |
| 11 | [URL 검증] | `/anime/1/guide/0/abc` | 서버 호출 없이 404 화면 | (→FR-6) |
| 12 | [모달 트리거] | 트리거 클릭 → 모달 스텁이 (2,5) 반환 | `/anime/{id}/guide/2/5`로 navigate — **결합면 = URL 하나**(스텁 인터페이스 단언) | (→FR-4, ARCH §6 LD-3) |
| 13 | [쿼리 키] | ko→en 언어 전환 | 키 `['guide', lang, …]` 분리로 재조회 발생 · 이전 언어 본문 잔존 없음 | (→ARCH §3, 구 D-53) |
| 14 | [챗봇 목업] | 렌더·클릭 | 네트워크 호출 0 · "준비 중" 표기 | (→FR-12) |
| 15 | [반응형] | 3개 뷰포트 스냅샷 | 모바일·태블릿·데스크톱 사용 가능(가로 스크롤 없음) — **티어: E2E(Playwright)**. jsdom의 `matchMedia` 스텁은 전 쿼리 미매치 고정이라 뷰포트 분기를 재현할 수 없다(CodeGen 2026-07-30 이관 · 375/768/1440 실브라우저 검증은 FDH-119 §3.1 실측에서 가로 스크롤 없음 확인) | (→NFR-1, SC-4) |
| 16 | [헤더] 장르 chip | `genreCode: "fantasy"` / `null` / 미지 코드 | chip 표시(번들 표시명) / 생략 / 생략(키 miss 방어 — 깨진 키 비노출) | (→FR-3, SD-12) |
| 17 | [배너] 비로그인 | 비로그인 렌더 / 로그인 렌더 | 배너 존재 · "회차 직접 고르기"가 모달 트리거(스텁)로 배선 / 배너 DOM 부재 | (→FR-6, `domain.md §0`) |
| 18 | [스크롤 로그인] 비회원이 페이지의 35%까지 내리면 가이드 문구의 로그인 창이 뜨고 그 회차 주소로 복귀 기록을 남긴다 | 비로그인 `/anime/{id}/guide/1/3` · 휠 입력 뒤 진행률 35% | 로그인 창(`auth.login.guide.title`·`subtitle`) · 복귀 기록 = 그 회차 주소 | (→`FDH-28 SD-1`) |
| 19 | [스크롤 로그인] 35%에 못 미치면 몇 번을 굴려도 뜨지 않는다 | 휠 스크롤 3번 · 모두 35% 미만 | 창 없음 · 복귀 기록 없음 | (→`FDH-28 SD-1`) |
| 20 | [스크롤 로그인] 사용자 입력 없이 35% 너머로 옮겨진 스크롤(뒤로 가기 복원)로는 뜨지 않고, 그 뒤 직접 굴리면 뜬다 | 입력 없는 스크롤로 50% → 휠 스크롤 | 첫 스크롤에 창 없음 / 휠 뒤 창 | (→`FDH-28 SD-1`) |
| 21 | [스크롤 로그인] 창을 닫으면 복귀 기록이 없고, 그 회차에서 더 내려도 다시 뜨지 않는다 | 창 → Esc → 60%·100%까지 휠 | 복귀 기록 없음 · 창이 다시 뜨지 않음 | (→`FDH-28 SD-1`, `decisions.md D-18`) |
| 22 | [스크롤 로그인] 다른 회차로 옮기면 그 회차에서 다시 본다 | 1/3에서 창 닫음 → 1/4로 navigate → 35% | 창 · 복귀 기록 = 1/4 주소 | (→`FDH-28 SD-1`) |
| 23 | [스크롤 로그인] 창이 떠 있는 채 가이드를 떠나면 창이 닫히고 복귀 기록이 없다 | 창이 떠 있음 → `/`로 navigate | 창 닫힘 · 복귀 기록 없음 | (→`FDH-28 SD-1`) |
| 24 | [스크롤 로그인] 로그인 사용자는 끝까지 내려도 뜨지 않는다 | 로그인 렌더 · 100%까지 휠 | 창 없음 | (→`FDH-28 SD-1`) |
| 25 | [스크롤 로그인] 신고 모달이 떠 있는 동안의 스크롤과 닫히며 되돌린 스크롤로는 뜨지 않고, 그 뒤 직접 굴리면 뜬다 | 신고 모달 열고 휠 50% → Esc → 입력 없는 스크롤 50% → 휠 | 앞 두 스크롤에 창·복귀 기록 없음 / 휠 뒤 가이드 로그인 창 | (→`FDH-28 SD-1`) |
| 26 | [스크롤 로그인] 비회원이 가이드를 35%까지 내려 읽으면 로그인 창이 뜨고, 닫으면 스크롤 잠금이 남지 않으며 더 내려도 다시 뜨지 않는다 | 실제 페이지 · 휠 25% → 휠 +15% → 닫기 → PageDown 2번 | 25%에 창 없음 / 35% 너머에 창 · 복귀 기록 = 그 회차 주소 / 닫은 뒤 본문 `position`·`overflow`가 비어 있음 · 스크롤이 35% 너머에 남음 · 복귀 기록 없음 / 더 내려도 창 없음 — **티어: E2E(Playwright)**. jsdom에는 레이아웃·실제 스크롤과 Astryx `Dialog`의 스크롤 잠금이 없다 | (→`FDH-28 SD-1`, `decisions.md D-18`) |
| 27 | [조회 배선] 링크의 미리 받기는 가이드를 조회하지 않고, 실제로 들어가면 조회한다 | 로그인 · 1화 렌더 → 2화 미리 받기(`router.preloadRoute`) → 페이저 「다음 회차」 누름 | 미리 받기에 가이드 조회 0회 / 누르면 2화로 옮기고 가이드 조회 1회 | (→FR-6, SPEC-FDH-7-serving 「최근 조회 부수효과」) |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 엔티티: 없음(서버 데이터는 TanStack Query 캐시가 전부). 읽는 로컬 저장 = `yris.readingHistory`(FDH-28 소유 어댑터 경유 — 직접 localStorage 접근 금지) · `yris.language`(i18next 소유 — 직접 읽지 않고 인스턴스에서).
- 화면 상태 전이: `pending`(라우터) → `정상 | 준비 중(blocks 0) | 오류(errorComponent)`. 모달 열림은 컴포넌트 로컬.
- 트랜잭션 경계: 해당 없음 — 이 슬라이스는 쓰기가 없다(착지 판정은 읽기 전용, 최근 조회 기록은 서버 부수효과 — FE 관여 없음. **비로그인 조회 성공 시 로컬 어댑터 갱신**은 FDH-28 계약(ARCH-FDH-28 §6 D-7 "FE가 조회 성공 콜백에서 로컬 갱신")의 이 화면 배선분이라 이 슬라이스가 콜백 1줄을 건다 — 갱신 로직 자체는 어댑터 소유). 스크롤 로그인 창이 뜰 때 남기는 로그인 복귀 기록(`yris.loginReturn`, 세션 저장소)도 FDH-28 모듈 경유다 — 기록 규칙은 `FDH-28 SD-1`.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **serving 계약**(FDH-116): 응답 스키마·오류. MSW 목으로 병행 — 목 데이터는 ARCH §5.1 형태(`contracts/fe-view/`가 blocks 예시의 정본).
- **FDH-28**: `reading-history` 조회(착지 입력) · 로컬 어댑터 모듈 · 인증 fetch 래퍼(`lib/api-client.ts`) · 로그인 창 스토어(`stores/auth-modal-store.ts` — 맥락 `guide`)·로그인 복귀 기록(`lib/login-return.ts`) · i18next 인스턴스. 전부 **구현 완료분 소비**.
- **FDH-100(회차 선택 모달)**: 미착수 — 트리거 숨김 + 스텁 인터페이스(`onSelect(season, episode) → navigate`)로 계약만 고정. 하드 게이트 아님.
- **FDH-26(공통 셸)**: `__root.tsx` 레이아웃·헤더 — 구현 완료분 위에 얹는다.
- **Astryx + Figma 값 정본**(ARCH §3): `theme-neutral` import 금지 · raw hex 금지 · 폰트 예외(경기천년제목체). 시안 정본 = Figma node 607-2 — **시안에 진행도 표시가 남아 있으면 시안이 정정 대상**(ARCH 열린 사항).

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 네트워크 3종 세트 — `schemas/guide.ts`(Zod) · `api/guide.ts`(`guideQueryOptions`) · MSW 핸들러(정상·준비 중·404)  (→FR-3·9)
- [ ] 2. 정규형 라우트 — loader 프리페치 · 미리 받기 끄기(`preload: false`) · `params.parse` · errorComponent · (필요시) `defaultPendingComponent`  (→FR-6, NFR-3)
- [ ] ✅ 체크포인트: 케이스 1·10·11·27 green
- [ ] 3. 착지 리다이렉트 라우트 — 로그인/비로그인 입력 분기 · 3분기 판정 · 실패 폴백  (→FR-6)
- [ ] 4. 헤더(장르 chip 포함)·비로그인 배너·목차·페이저·챗봇 목업 컴포넌트 + 비로그인 조회 성공 콜백(로컬 어댑터 갱신 1줄)  (→FR-3·6·12)
- [ ] 5. 준비 중 화면 · 모달 트리거(스텁 계약)  (→FR-9·4)
- [ ] ✅ 체크포인트: 케이스 2~9·12~15 green
- [ ] 6. 스크롤 로그인 창 배선 — `useGuideScrollLogin`을 페이지에서 회차 키로 호출  (→`FDH-28 SD-1`)
- [ ] ✅ 체크포인트: 케이스 18~26 green

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 착지 리다이렉트 중 그 작품 이력이 **다른 작품 것만** 있음 → 1화(작품 스코프 판정 — 전역 최근 회차 아님).
- `landing`이 가리키는 회차가 이후 어드민 조치로 404가 됨 → 정규형 도착 후 errorComponent(착지 판정은 재시도하지 않는다 — 루프 방지).
- 언어 전환 중 refetch 동안 이전 화면 유지 여부: 본문을 로딩 상태로 전환(구 D-53 — 이전 언어 본문 잔존 금지).
- 새로고침·URL 직접 공유: 정규형은 상태 없이 재현(검색·필터 없음 — search params 불요).
- `blocks` 목차와 본문 순서: 응답 순서 그대로(서빙 SK 순) — 셸은 재정렬하지 않는다(의미 순서는 `contracts/fe-view/`·FE 상수 몫이면 `block-registry`에서).
