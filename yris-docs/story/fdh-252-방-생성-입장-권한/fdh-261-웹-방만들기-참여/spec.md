# Spec: 같이보기 방 생성·입장·권한 — 웹 방 만들기·참여 (web-join)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-252-web-join |
| 도메인 | FE (`yris-core-web`) |
| 목적 | 웹에 방 만들기 모달·참여 동작·방 주소 모달·비밀번호 입력을 두고, 입장 판정 뒤 확장에 방을 넘기며, 비회원을 로그인 뒤 원래 자리로 돌려보내는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (Approved) · ARCH-FDH-252 (Approved) · SPEC-FDH-252-room-core (Approved) · SPEC-FDH-252-private-room (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-22 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · `C-n` = [constraints.md](../../../context/constraints.md) · 「room-core §n」 = [SPEC-FDH-252-room-core](../fdh-222-공개방-기반-서버/spec.md) · 「private-room §n」 = [SPEC-FDH-252-private-room](../fdh-224-비번방-비밀번호/spec.md) · 「FDH-260」 = [SPEC-FDH-252-web-lobby](../fdh-260-웹-로비-메인블록/spec.md) · 「core-profiles」 = [SPEC-FDH-252-core-profiles](../fdh-262-내부-프로필-조회/spec.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html) · 「FDH-234 US-n·SD-n」 = [PRD-FDH-234](../../fdh-234-확장-설치와-복귀/prd.md)·[FDH-234 장부](../../fdh-234-확장-설치와-복귀/decision.md) · 「FDH-264」 = [SPEC 작품 조회 서버](../../fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md) · FE 규칙 = `context/frontend/`의 conventions·testing·design-system. 화면 번호(2a~4b·1h)는 Figma 「💻 FDH-252 같이보기 방 생성·입장」(프레임 노드 ID는 §3.11), W-n은 FDH-234 Figma 화면 번호, A1·A2·R1~R3·U1~U4는 계약 8-1 고정 데이터 이름. §4 케이스 표의 `#`는 이 문서 로컬 번호다. 코드 사실은 `yris-core-web` origin/develop 기준이다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-core-web` 한 PR
  - 방 만들기 모달 `/cowatch?create=1` — 입력(2a~2c·2g), 방장 방 수 미리 확인(2f), 완료 화면(2d)
  - 참여 동작 — 로비 카드(공개·비번)·메인 같이보기 블록(큰 카드·캐러셀 카드)·방 모달·FDH-234 복귀 화면(W11)이 부르는 훅 하나
  - 방 모달 `/cowatch/rooms/$roomId` — 공개 4a, 비번 3a~3d, 없는 방 4b, 인계 완료 3e
  - 확장 확인·넘김 `lib/cowatch-extension.ts`(계약 4-3)
  - 비회원 로그인 창(1h)과 로그인 뒤 복귀, 만들기 입력값의 같은 탭 보관
  - FDH-234 화면(W10·W10b·W12) 자리의 스텁 페이지
- 도메인: FE
- 연결: PRD [FR-1, FR-2, FR-3(입력 규칙), FR-5, FR-6, FR-11(US-2-4), NFR-2, NFR-5, US-1, US-2, US-3, US-5] / Architecture [§3 Frontend, §5.1, §5.4, §5.5, §6 D-1, §7, §11] / 장부 [SD-2, SD-12, SD-13, SD-14, SD-21] · FDH-234 [SD-11, US-7-4] / 계약 [1-1, 1-2, 3-4, 4-1, 4-2, 4-3, 6-1, 8-1]
- 이 슬라이스 밖(FDH-260 web-lobby): 로비·카드·메인 블록, `cowatch.tsx` 교체와 `<Outlet />`, 공용 fetch 래퍼의 대상 주소 인자, 두 환경 변수(`VITE_COWATCH_API_BASE_URL`·`VITE_COWATCH_EXTENSION_ID`) 선언과 dev 서버·E2E·배포 주입, 공용 목 고정 데이터 모듈
- 이 슬라이스 밖(그 밖): W10·W10b·W11·W12의 실제 화면과 확장(FDH-234·232) · 서버 판정(room-core·private-room·FDH-228)

## 2. 동작 명세 (Behavior Spec — EARS)

### 방 만들기 (→FR-1, FR-3, US-1, US-3-1·3-2, SD-12)
- WHEN 로그인이 확정된 사용자가 `/cowatch?create=1`에 있으면, THE SYSTEM SHALL 로비 위에 만들기 모달을 열고 확장 확인·참여 목록 조회·입력값 복원을 한 번씩 한다.
- WHILE 세션이 미확정이면, THE SYSTEM SHALL 만들기 모달을 그리지 않고 확인·조회도 하지 않는다.
- IF 참여 목록에 `me.isHost`가 참인 방이 있거나 생성 응답이 409 `host-room-limit-reached`면, THEN THE SYSTEM SHALL 2f(배너 + 「방 만들기」 비활성)를 보인다. 참여 목록 조회가 실패하면 확인 없이 진행한다.
- WHILE 입력이 §3.3 규칙을 어기거나 흐름이 진행 중이면, THE SYSTEM SHALL 「방 만들기」를 비활성으로 둔다.
- IF 고른 작품(복원한 작품 포함)의 상세가 404 `cowatch-title-not-found`면, THEN THE SYSTEM SHALL 작품 선택과 회차 범위를 풀고 「지원 목록에서 빠진 작품이에요」를 보여 다시 고르게 한다.
- WHEN 「방 만들기」를 누르면, THE SYSTEM SHALL §3.5의 확장 판정을 통과한 경우에만 `POST /v1/rooms`를 보내고, 성공하면 입력값을 지우고 로비 쿼리를 무효화한 뒤 2d를 보인다.
- IF 생성이 실패하면, THEN THE SYSTEM SHALL §3.2 표의 화면을 보이고 입력값을 유지한다.
- WHEN 로비 작품 칸(FDH-260 §2)에서 작품을 누르면, THE SYSTEM SHALL 만들기 입력값 보관본에 그 작품을 심은 뒤 「방 만들기」와 같은 동작을 한다. 보관본이 이미 같은 작품이면 그대로 두고, 다른 작품이거나 없으면 작품만 든 보관본으로 바꾼다(SD-21).

### 참여 (→FR-2, FR-5, US-2-1~2-3, US-3-3·3-4, US-5-1·5-3, SD-2)
- WHEN 로그인 사용자가 로비 공개방 카드·메인 블록 카드(FDH-260 — 큰 카드·md 이상 캐러셀 카드의 「참여하기」, md 미만 캐러셀 카드 전체)·공개방 모달·W11(공개방)에서 「참여하기」를, 또는 비번방 모달에서 비밀번호와 함께 「참여하기」를 누르면, THE SYSTEM SHALL §3.5 순서로 입장을 요청하고 성공하면 확장에 방을 넘긴다.
- WHEN 로그인 사용자가 로비 비번방 카드나 W11(비번방)에서 「참여하기」를 누르면, THE SYSTEM SHALL 입장 요청 없이 그 방 주소로 이동해 3a를 연다.
- THE SYSTEM SHALL 이미 참여 중인 방을 따로 표시하지 않고, 비번방은 참여자에게도 비밀번호를 다시 묻는다.
- IF 입장이 거절되면, THEN THE SYSTEM SHALL §3.2 표의 화면을 보이고 확장에 넘기지 않는다. 모달 밖(로비 카드·메인 블록 카드·W11)에서 난 거절은 방 주소 모달로 옮겨 그 화면으로 보인다.
- IF 429 `join-attempts-exceeded`면, THEN THE SYSTEM SHALL `retryAfterMs`가 지날 때까지 비밀번호 입력과 「참여하기」를 막는다(3c).

### 방 주소 진입 (→FR-5, US-5-2, SD-13)
- WHEN 로그인 사용자가 `/cowatch/rooms/{id}`로 들어오면, THE SYSTEM SHALL 방 단건을 읽어 로비 위에 모달(공개 4a · 비번 3a)을 열고, 도착만으로 입장하지 않는다.
- IF 방 ID 형식이 틀리거나 응답이 404면, THEN THE SYSTEM SHALL 4b를 보인다. `status`가 `ENDED`면 W12로 교체 이동한다.

### 확장 확인·넘김 (→FR-6, SD-14, ARCH §5.4)
- WHEN 로비·메인 블록(방 카드가 보일 때)·방 모달·만들기 모달이 뜨면, THE SYSTEM SHALL 확장 확인을 미리 보내 결과를 그 화면 수명 동안 들고 있는다.
- IF PC 크롬 계열이 아니거나 확장이 없거나 확장과 웹의 규약 번호 차이가 2 이상이면, THEN THE SYSTEM SHALL 입장·생성 요청 없이 각각 W10b·W10으로 보낸다(W10 사유는 미설치·업데이트·새로고침 — §3.4).
- WHEN 입장이 성공하거나 완료 화면에서 「방 입장하기」를 누르면, THE SYSTEM SHALL 그 클릭 처리 안에서 `open-room`을 한 번 보내고 인계 완료(3e)를 보인다.
- IF 보내기 직전 사용자 활성화가 만료됐으면, THEN THE SYSTEM SHALL 보내지 않고 「넷플릭스에서 열기」 버튼을 보인다.
- IF 입장·생성 응답 전에 호출한 화면이 닫히면, THEN THE SYSTEM SHALL 응답 뒤 넘김·이동·완료 화면을 하지 않는다.
- THE SYSTEM SHALL 클릭과 넘김 사이에 새 창 열기·클립보드 쓰기 같은 활성화 소비 API를 부르지 않는다.

### 비회원 (→FR-11, US-2-4, SD-13)
- WHEN 비회원이 참여하기·방 만들기를 누르거나 방 주소·`/cowatch?create=1`로 들어오면, THE SYSTEM SHALL 방을 조회하지 않고 같이보기 문구의 로그인 창(1h)을 열며 돌아올 주소를 기록한다. 로비 카드·「방 만들기」는 진입 로그인 창(FDH-260 §2, FDH-28 SD-2)을 닫은 뒤에 누른다. 방 주소·`/cowatch?create=1`로 들어오면 진입 로그인 창은 뜨지 않고 이 창만 뜬다.
- WHEN 로그인이 확정되고 인증 모달·가입 퍼널이 닫히면, THE SYSTEM SHALL 기록한 주소로 교체 이동한다(자동 입장 없음).
- IF 비회원이 로그인 없이 로그인 창을 닫으면, THEN THE SYSTEM SHALL 기록을 지우고 방 모달·만들기 모달을 닫는다.

### 비밀번호 비노출 (→FR-3, NFR-2, SD-2)
- THE SYSTEM SHALL 비밀번호를 입력란에서 가리지 않되 요청 본문 밖(주소·history state·브라우저 저장소·콘솔 로그·완료 화면)에 싣지 않는다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 파일 배치

| 위치 | 내용 |
|---|---|
| `schemas/cowatch.ts` | 방 스냅샷·참여 목록·작품 목록·작품 상세(계약 6-1) Zod 스키마를 더한다(로비 요약·`episodeRefSchema`·`animeTitleSchema`는 FDH-260). 작품 목록은 `{items[{cowatchTitleId, animeId, title}], page, size, total}`, 작품 상세는 `{cowatchTitleId, animeId, title, seasons[{number, episodes[{cowatchEpisodeId, episodeId, number, netflixVideoId, netflixUrl, urlStatus, runtimeSec}]}]}`이고 `animeId`·`episodeId`(이은 우리 작품·회차)·`netflixVideoId`·`netflixUrl`·`runtimeSec`는 nullable이다 — 화면은 `episodeId`를 쓰지 않고 `animeId`는 자동완성의 가이드 태그에만 쓴다. 작품명은 `animeTitleSchema`(`{ko, en}`, 둘 다 nullable)다. 계약 1-2대로 `z.object`(모르는 필드 무시), `status`·`visibility`·`urlStatus`는 `z.string()`으로 받고 알려진 값만 분기한다 — 성공 응답 strict 관례와 다른 이유를 파일 주석에 적는다. 스냅샷 필드는 아래 표 |
| `api/cowatch-rooms.ts` | `createRoom`·`joinRoom` mutation 함수, `roomQueryOptions(roomId)`(`['cowatch-rooms', 'detail', roomId]`, 4xx·형식 오류는 재시도하지 않음), `participationsQueryOptions`(`['cowatch-rooms', 'participations']`, `staleTime: 0` — 만들기 모달이 뜰 때마다 새로 받는다). 모두 `target: 'cowatch'`, `auth: true` |
| `api/cowatch-titles.ts` | `cowatchTitleSearchInfiniteOptions(query)` — `GET /v1/cowatch/titles?query=&page=`, 키 `['cowatch-titles', 'search', query]`, `initialPageParam: 1`, `page × size < total`이면 `page + 1` 아니면 `undefined`, 앞뒤 공백을 걷은 검색어가 비면 `query`를 싣지 않는다. `cowatchTitleDetailQueryOptions(cowatchTitleId)` — `GET /v1/cowatch/titles/{cowatchTitleId}`, 키 `['cowatch-titles', 'detail', cowatchTitleId]`, 404는 재시도하지 않음. 모두 `target: 'cowatch'`, `auth: false` |
| `schemas/problem-detail.ts` | `retryAfterMs`(선택 정수) 가산, `ERROR_TYPES`에 계약 3-4 방 슬러그·`join-attempts-exceeded`·계약 6-1 `cowatch-title-not-found` 가산 |
| `hooks/use-extension-probe.ts` · `hooks/use-room-join.ts` | 확인 결과 보관, 참여 동작(§3.5). 로비·메인 블록이 같이 쓰는 공용 핸들러와 마운트 확장 확인 훅(FDH-260)·W11(FDH-234)도 이 둘을 쓴다 |
| `lib/login-return.ts` · `hooks/use-login-return.ts` | 커밋 4f6e3be에서 걷은 두 파일을 되살린다(§3.7) |
| `lib/cowatch-extension.ts` · `lib/cowatch-create-draft.ts` · `routes/cowatch.rooms.$roomId.tsx` | §3.4 · §3.7 · §3.6 |
| `router.tsx` | `HistoryState`에 `cowatchFromLobby?: true`·`cowatchJoin?: {roomId, outcome: 'done' \| 'expired' \| 'rejected', ottUrl: string \| null, errorType?: string}`를 더한다(`reportPrefill` 선례) |
| `components/cowatch/` | 만들기 모달(폼·작품 자동완성·회차 범위·2d로 나눔)·방 모달·비밀번호 칸·`HandoffPanel`(3e와 활성화 만료 상태)·가운데 정렬 상태 화면(3d·4b·방 정보 실패). 모양은 §3.11 |
| `mocks/handlers.ts` · `mocks/extension.ts` | 생성·입장·단건·참여 목록·작품 핸들러. 방은 FDH-260의 공용 목 고정 데이터 모듈을 읽어 로비에 보이는 어떤 방이든 단건이 404가 되지 않고, 생성한 방은 그 모듈의 `addMockRoom`으로 더한다(되돌리기는 FDH-260이 `test/setup.ts`에 둔 `resetMockCowatchRooms`가 맡는다). 목 규칙은 아래 |
| `test/setup.ts` | `afterEach`에 `window.sessionStorage.clear()` 가산(목 고정 데이터 되돌리기는 FDH-260이 이미 둔다) |

방 스냅샷 스키마(계약 4-1 모양, 가림 필드 집합은 계약 4-2 — private-room §3.6):

| 구분 | 필드 |
|---|---|
| 필수 | `roomId`·`title`·`status`·`visibility`·`createdAt`·`viewerCount`(0 이상 정수) · `anime{cowatchTitleId, animeId, title(animeTitleSchema), coverAssetUrl}` · `episodeRange{start, end}`(`episodeRefSchema` 재사용 — `{cowatchEpisodeId, season, episode}`, `cowatchEpisodeId`만 필수) · `host{userId}` |
| nullable | `anime.animeId`(이은 우리 작품, 방 모달은 쓰지 않는다)·`anime.title.ko`·`anime.title.en`·`anime.coverAssetUrl`·`host.nickname`·`host.nicknameCode`·`hostVersion`·`endedAt`·`me{userId, isHost}`·`sync`·`subscribe` · `sync` 안의 `episode`(`episodeRefSchema`)·`ott`·`ott.url` |

목 규칙: cowatch 목 핸들러는 요청자를 U3로 본다. 참여 목록 기본값은 R1 한 건(`me.isHost: false`)이라 2f가 없다. 단건 R1은 `me` 있음·`isHost: false`, R2는 private-room §3.6대로 가린 비참여자 스냅샷, 나머지 방은 `me: null`이다. `nicknameCode`는 6자리 숫자 문자열(U1 `001233` 식)로 둔다. 강퇴·상한·참여자 비번방 같은 변형은 `server.use`로만 만든다. 작품 목록·상세 핸들러는 계약 8-1의 A1(`cowatchTitleId` 17, 시즌 2 회차 1~12 = `cowatchEpisodeId` 4127~4138)과 A2(`cowatchTitleId` 23, 시즌 1 회차 1~3)를 둔다. A2 회차 1~3의 `cowatchEpisodeId`는 room-core 대체 구현이 정한 2301~2303을 그대로 쓴다. 목록은 `page` 1부터 20개씩이고, `query`가 없으면 서버와 같은 순서(가이드 있는 작품 먼저, 그다음 작품명 순 — A1 「진격의 거인」 → A2 「예시 작품」), 있으면 두 언어 작품명을 대소문자·공백을 무시한 부분 일치로 거른다. 두 작품 밖 ID의 상세는 404 `cowatch-title-not-found`다. 작품 목록·상세 고정 데이터는 B 계약 8-1 값에 맞춘다 — A1은 `animeId` 9·회차 `episodeId` 5127~5138(이은 우리 회차)·`runtimeSec` 전부 1,560, A2는 `animeId`·회차 `episodeId` null·회차 3 `runtimeSec` null. 검색어가 앞뒤 공백을 뺀 코드 포인트로 100자를 넘으면 400 `invalid-request`다(FDH-264 §2).

로비 라우트의 `validateSearch`(FDH-260 파일)에 `create: z.coerce.number().pipe(z.literal(1)).optional().catch(undefined)`를 더한다 — 주소 직접 진입(숫자 `1`)과 문자열 `'1'`을 같은 값으로 받는다.

### 3.2 요청과 오류 → 화면

생성 본문은 `{title(앞뒤 공백을 걷은 값), visibility, cowatchTitleId, episodeRange:{startCowatchEpisodeId, endCowatchEpisodeId}}`에 `PRIVATE`일 때만 `joinCode`를 싣는다 — 공개방으로 바꾸면 키 자체를 뺀다(room-core 케이스 14의 400). 입장 본문은 공개방 `{}`, 비번방 `{joinCode}`다. `joinCode`는 숫자만인 비밀번호도 문자열로 싣는다 — 서버는 JSON 타입을 바꿔 받지 않아 숫자로 가면 400이다(room-core §2 요청 본문 타입). 화면은 `ApiError.type`만 보고 `detail`은 쓰지 않는다.

| 요청 | 결과 | 화면 |
|---|---|---|
| 생성 | 422 `room-title-rejected` | 방 제목 칸 아래 2e(걸린 낱말 비표시) |
| 생성 | 409 `host-room-limit-reached` | 2f |
| 생성 | 409 `room-creation-in-progress` | 모달 배너 「잠시 뒤 다시 시도해 주세요」, 버튼 재활성 |
| 생성 | 422 `anime-not-supported`·`episode-range-invalid` | 모달 배너 + 작품 상세 다시 받기(결과는 §3.3) |
| 입장(비번) | 403 `join-condition-failed` · 400 `invalid-request` | 3b(입력값 유지, 대소문자 안내) |
| 입장 | 429 `join-attempts-exceeded` | 3c — `retryAfterMs` 뒤 자동 재활성(값이 없으면 [비공개]초) |
| 입장 | 403 `kicked` | 3d(방 요약 없는 전용 상태 — §3.11) |
| 입장 | 409 `room-ended` | W12로 이동(방 ID) |
| 입장 | 404 `room-not-found` | 4b |
| 생성·입장·단건·참여 목록 | 401(재발급 실패) | 로그인 창(1h) + 복귀 기록(방 주소, 만들기 쪽은 `/cowatch?create=1`). 래퍼가 세션을 비우므로 방 모달·만들기 모달 자리는 비회원 규칙(§3.6·§3.7)을 따른다 |
| 생성·입장 | 그 밖의 4xx·5xx·`network-error` | 모달 배너 「잠시 뒤 다시 시도해 주세요」, 입력 유지, 버튼 재활성 |

낙관적 업데이트는 없다(ARCH §5.5). 생성 성공 뒤 `['cowatch-rooms']` 접두를 무효화한다.

### 3.3 만들기 입력 규칙 (room-core §3.1·private-room §3.1 미러)

| 필드 | 규칙 |
|---|---|
| 작품 | 자동완성에서 고른 값(`cowatchTitleId`)만(계약 6-1 목록은 지원 작품뿐). 300ms 디바운스, 드롭다운 끝에서 다음 페이지. 검색어가 비거나 공백뿐이면 `query` 없이 `page=1`부터 불러 첫 목록(가이드 있는 작품 먼저, 그다음 작품명 순 — 계약 6-1)을 보인다(2g). 검색은 서버가 두 언어 작품명을 함께 맞춘다. 작품명은 FDH-260 `lib/anime-title.ts`로 고른다 — 자동완성 항목 목록은 `useAnimeTitlePicker()`가 돌려준 함수를 map 안에서, 고른 값 하나는 `useAnimeTitle`로(표시 언어 → 다른 언어 → 「작품 정보 없음」). 고른 작품의 상세가 404 `cowatch-title-not-found`면(목록에서 고른 뒤 지원 목록에서 빠진 경우, 입력값 복원 포함) 작품 선택과 회차 범위를 풀고 작품 칸 아래 「지원 목록에서 빠진 작품이에요」를 보인다. 다른 작품을 고르면 안내가 사라진다. 항목의 `animeId`가 있으면(이은 우리 가이드 작품이 있음) 「가이드 있음」, 없으면 「가이드 없음」 태그 — FDH-260 카드의 「가이드 없음」과 같은 기준. 닫힌 선택 칸·드롭다운 안 검색 입력·고른 작품 아래 줄은 §3.11. 검색 입력은 `maxLength={100}`이다 — 서버가 앞뒤 공백을 뺀 코드 포인트로 100자를 넘는 검색어에 400을 주므로(FDH-264 §2) 입력 자체를 막는다. `maxLength`는 UTF-16 단위라 코드 포인트로는 100자를 넘을 수 없고, 붙여넣기도 100자에서 잘린다 |
| 회차 범위 | 고른 작품 상세의 시즌·회차에서 시작·끝을 각각 시즌 선택 + 회차 선택으로 고른다(4칸, 값은 회차의 `cowatchEpisodeId`). 작품을 고르면(로비 작품 칸에서 심은 작품과 회차 없이 복원한 작품 포함) 상세가 온 뒤 시작을 고를 수 있는(`OK`) 회차 중 가장 앞 회차, 끝을 고를 수 있는 회차 중 가장 뒤 회차로 채우고 두 시즌 칸은 그 회차의 시즌으로 둔다 — 링크가 다 있으면 가장 앞 시즌의 첫 회차부터 가장 뒤 시즌의 마지막 회차까지다. 고를 수 있는 회차가 없으면 시즌·회차 칸을 모두 비운다. 한쪽 시즌이나 회차를 사용자가 바꾼 뒤에는 그쪽을 다시 채우지 않고, 같은 작품을 다시 고르면 범위를 그대로 둔다. 기본 범위는 보관본에 넣지 않는다(손대지 않은 쪽은 null로 남아 다시 열 때 그때의 상세로 채운다). 회차 드롭다운은 같은 쪽 시즌 칸의 회차만 보이고, 시즌을 바꾸면 같은 쪽 회차 칸을 비운다. 항목 표시는 TMDB 시즌 번호·화 번호뿐(NFR-5). `urlStatus`가 `OK`가 아닌 회차는 회차 목록에 넣지 않고, 그런 회차뿐인 시즌은 시즌 목록에서도 뺀다(서버는 허용하지만 화면이 더 엄격하다 — 계약 6-1). 시즌 칸의 「첫 시즌」은 이렇게 남은 시즌 중 첫 시즌이다. 범위 사이에 낀 링크 없는 회차는 막지 않는다. `(시즌 number, 회차 number)` 순서로 시작 ≤ 끝, 같음·시즌 걸침 허용, 역전이면 끝 시즌·끝 회차 칸을 오류로 표시하고 범위 아래 인라인 오류(2b) |
| 방 제목 | 앞뒤 공백을 걷은 뒤 코드 포인트(`[...s].length`) 1~50, `/[\p{Cc}\p{Zl}\p{Zp}]/u`면 거부. `maxLength` 속성은 UTF-16 단위라 쓰지 않는다. 모달을 열 때 제목이 비어 있으면(보관본이 없거나 보관본 제목이 빈 값) 「{닉네임}의 방」(`roomTitle.default`)으로 채운다 — 닉네임은 `myProfileQueryOptions`의 `nickname`이고, 프로필이 늦게 오면 온 때 채운다. 모달 안에서 사용자가 지운 제목은 다시 채우지 않는다. 닉네임이 빈 값이면 빈 칸이다. 기본 제목은 보관본에 넣지 않고(빈 값으로 남아 다시 열 때 그때의 닉네임으로 채운다) 검사는 사용자 입력과 같다(닉네임 상한 20자라 50자 안). 「방 만들기」를 누르면 보이는 제목·범위를 손댄 값으로 굳힌다 — 범위 거절 뒤 상세를 다시 받아도 기본 범위가 다른 회차로 옮겨 가지 않고 케이스 16처럼 그 칸이 빈다 |
| 방 종류 | 공개·비번방 카드 두 개(§3.11). 기본값은 Figma 2a(공개) |
| 비밀번호 | 비번방일 때만 보이고 필수. `^[A-Za-z0-9]{4,20}$`(앞뒤 공백을 걷지 않는다). `type="text"`·`autocomplete="off"`·`spellcheck={false}`, 아래 규칙 안내(2b). 형식이 틀린 동안 규칙 안내를 오류색으로 바꾼다(시안에 없는 변형 — 현행 유지) |

작품 조회 상태:

| 조회 | 로딩 | 실패 | 그 밖 |
|---|---|---|---|
| 자동완성 목록 | 드롭다운 안 `Spinner` | 드롭다운 안 한 줄 + 「다시 시도」 | 0건이면 「찾는 작품이 없어요」. 지원 작품 안내 두 줄은 결과와 상관없이 드롭다운 맨 아래(2g) |
| 작품 상세 | 회차 칸 비활성 + `Spinner` | 404 `cowatch-title-not-found`면 위 작품 행대로 선택을 풀고 「지원 목록에서 빠진 작품이에요」. 그 밖 실패는 회차 칸 아래 한 줄 + 「다시 시도」, 「방 만들기」 비활성 | — |
| 422 뒤 상세 재요청 | 같음 | 위 상세 실패와 같고 배너는 유지한다 | 200이면 고른 회차가 상세에 없거나 `OK`가 아닌 칸만 비운다 |

비번방 모달(3a)의 비밀번호 칸도 같은 입력 속성이다. 빈 값이어도 「참여하기」는 활성이고(Figma 3a), 빈 값이나 형식이 틀린 값으로 누르면 요청 없이 3b를 보인다.

### 3.4 확장 확인·넘김 (`lib/cowatch-extension.ts`, 계약 4-3)

- `isSupportedBrowser()` — `navigator.userAgentData`가 있고 `mobile`이 거짓이면 참(브랜드는 보지 않음), `userAgentData`가 없으면 거짓(W10b, FDH-234 SD-4).
- `probeExtension()` — PC 크롬 계열이 아니면 `unsupported`를 곧바로 돌려준다(메시지 없음). `window.chrome?.runtime?.sendMessage`가 없거나 확장 ID가 비었거나 콜백에서 `chrome.runtime.lastError`가 있으면 기다리지 않고 `missing`, 1초 안에 응답이 없으면 `missing`, 응답이 `{installed: true, protocolVersion: 정수}` 모양이 아니면 `outdated`, 모양이 맞으면 아래 호환 판정대로 `ready`·`outdated`·`web-outdated`. 확장 ID는 FDH-260이 배선한 값을 호출 때마다 읽는 함수 하나로 받는다(모듈 상수로 붙잡지 않는다).
- 호환 판정은 `checkProtocol(extVersion, webVersion = COWATCH_PROTOCOL_VERSION)` 한 함수다(FDH-234 SD-11 — 웹과 확장은 각자 지금 규약과 직전 규약을 받는다). 웹이 아는 규약 번호 W(지금 1)와 확장 응답 번호 E의 차이가 1 이하면 `ready`. E ≤ W−2면 확장이 뒤처진 것이라 `outdated`(W10 사유 `update`). E ≥ W+2면 웹이 뒤처진 것이라 `web-outdated`(W10 사유 `reload` — 설치 안내 화면이 「페이지를 새로고침해 주세요」를 보인다). 웹이 뒤처진 경우는 확장을 업데이트해도 풀리지 않아 업데이트 안내와 나눈다(FDH-234 US-7-4). 판정 결과로 웹이 스스로 새로고침하지는 않는다.
- `sendOpenRoom(roomId, ottUrl)` — `{type: 'open-room', roomId, ottUrl}`을 응답을 기다리지 않고 보낸다. 콜백은 `lastError`를 읽고 버리기만 한다. `ottUrl` = 스냅샷 `sync?.ott?.url ?? null`, 넷플릭스 URL에 파라미터를 붙이지 않는다.
- `hasTransientActivation()` — `navigator.userActivation?.isActive ?? true`(API가 없는 환경은 보낸다).
- `@types/chrome` 없이 쓰는 최소 타입만 모듈 안에 선언한다.
- `useExtensionProbe()`는 마운트 때 한 번 확인하고 `{result, awaitResult()}`를 돌려준다. `awaitResult`는 진행 중 확인(최대 1초)을 기다린다. 결과는 메모리에만 둔다.
- 목 dev의 가짜 확장은 `chrome.runtime`이 없을 때만 심고 `userAgentData`는 건드리지 않는다. dev 서버·E2E에도 고정 테스트 확장 ID가 실리는 것은 FDH-260 배선이다.

### 3.5 참여 동작 순서 (`useRoomJoin`)

`join({roomId, visibility, joinCode?}, from)` — `from`은 `'modal'`(방 모달), `'lobby'`(로비 카드), `'external'`(메인 블록·W11 등 로비 밖 화면)이다. 공용 핸들러(FDH-260)는 부른 자리가 `'lobby'`면 `'lobby'`로, `'main'`이면 `'external'`로 부른다. 클릭부터 흐름이 끝날 때까지 진행 중 플래그를 세워 부른 쪽 버튼을 막는다(1·3단계 대기 포함).

1. 세션이 미확정이면 부팅 세션을 기다린다. 비회원이면 복귀 기록(`/cowatch/rooms/{id}`)을 남기고 로그인 창(1h)을 연다 — 끝.
2. `visibility`가 `PRIVATE`이고 `joinCode`가 없으면(로비 비번 카드·W11) 입장 요청 없이 방 주소로 push 이동해 3a를 연다 — 끝. 비번방 모달이면 형식 검사 — 틀리면 요청 없이 3b.
3. 확인 결과를 기다린다: `unsupported` → W10b, `missing`·`outdated`·`web-outdated` → W10(방 ID·사유 `missing`·`update`·`reload`). 끝.
4. 입장 요청. 거절이면 §3.2.
5. 성공: `hasTransientActivation()`이면 `sendOpenRoom` 후 인계 완료(3e), 아니면 활성화 만료 상태(「넷플릭스에서 열기」 — 누르면 그 클릭으로 `sendOpenRoom` 후 3e). 3e의 「패널 다시 열기」는 같은 `{roomId, ottUrl}`을 다시 보낸다. 세 버튼은 `HandoffPanel` 한 컴포넌트다.
6. `from`이 `'modal'`이 아니면, 페이지를 옮기는 결과(W10·W10b·W12)와 로그인 창을 뺀 모든 결과(3e·활성화 만료·거절)를 방 주소로 push 이동해 `cowatchJoin`으로 싣고 모달이 그 화면으로 연다(§3.6). 거절이면 모달이 §3.2 표의 화면(3d·4b·배너)을 그대로 쓴다.

방 주소로 가는 모든 이동은 지금 로비 search(`visibility`·`cowatchTitleId`·`title`·`sort`)를 그대로 싣고(`'external'`로 부른 메인 블록·W11처럼 로비 밖 화면이면 실을 로비 search가 없어 search 없이 간다 — 부른 화면의 search를 옮겨 싣지 않는다), `from: 'lobby'`면 `cowatchFromLobby: true`를 함께 싣는다. 로비 위 모달을 여닫는 이동에는 모두 `resetScroll: false`를 준다 — 방 주소로 가는 push·replace(2d 「방 입장하기」 포함), §3.6 닫기의 `/cowatch` replace, §3.7 「방 만들기」의 `create: 1` push와 `create` replace 제거, 로그인 창 닫힘의 주소 정리다. 모달 아래 로비가 그대로 있으므로 스크롤 위치를 지킨다(FDH-260 §3.2). 뒤로 가기로 닫는 경우는 라우터의 스크롤 복원이 맡는다. 성공 뒤 처리(4 이후)는 `useMutation` 정의가 아니라 `mutate(…, { onSuccess, onError })` 호출 쪽 콜백에 둔다 — 부른 화면이 언마운트되면 콜백이 불리지 않아 넘김·이동이 없다.

만들기의 「방 만들기」는 3을 같은 순서로 거친다(1은 모달이 로그인 뒤에만 열려 생략) — W10·W10b에는 방 ID 대신 만들던 방 표시를 싣고, 입력값은 남긴다. 완료 화면(2d)의 「방 입장하기」는 입장 요청 없이 들고 있는 확인 결과로 3(이번엔 방 ID)·5를 거친 뒤 방 주소로 **replace** 이동한다(`create`만 뺀 로비 search, `cowatchFromLobby` 없음, `ottUrl`은 대개 null). 그래서 3e를 닫으면 `/cowatch`로 가고 만들기 모달이 다시 열리지 않는다. 2d의 「링크 복사」는 `navigator.clipboard.writeText`로 쓰고, 거부되면 안내를 보이고 읽기 전용 주소 칸을 전체 선택한다.

### 3.6 방 모달 라우트 (`/cowatch/rooms/$roomId`)

- `beforeLoad`: 첫 줄에서 `isCowatchEnabled()`가 거짓이면 `redirect({ to: '/cowatch', replace: true })`. 이어서 `ensureBootSession`을 기다려 판정만 하고 `{isMember}`를 context로 넘긴다. 기록 저장·로그인 창 같은 부수 효과는 두지 않는다 — 라우터가 `defaultPreload: 'intent'`라 링크 hover에도 `beforeLoad`·`loader`가 돈다.
- `loader`: 비회원이면 조회하지 않는다. 방 ID가 `^r_[0-9a-f]{32}$`가 아니면 조회 없이 4b. 아니면 단건을 `ensureQueryData`로 받고 `ENDED`면 W12로 `redirect`(replace).
- 컴포넌트: 비회원이면 모달을 그리지 않고 마운트 효과에서 §3.5-1(기록·로그인 창)을 한다.
- `errorComponent`(가이드 라우트 선례 — 셸과 로비는 살아 있다): 404·스키마 오류 → 4b, 401 → 비회원과 같은 처리, 그 밖 → 모달 안 방 정보 실패 상태(§3.11, 「다시 시도」 = `router.invalidate()`). `status`가 `LIVE`·`ENDED` 밖의 값이면 같은 실패 화면이다.
- `LIVE` 공개방은 4a, 비번방은 3a(모양은 §3.11). 4a는 LIVE 태그·시청자 수·작품명, 방 제목, 「지금 n화」 칩·회차 범위·방장·시작 시각을 보인다. 3a 요약은 방 제목·작품명·회차 범위·시청자 수이고 방장은 없다. 「지금 n화」는 `sync.episode`가 있을 때만 보인다(비번방 비참여자는 `sync`가 null — private-room §3.6). 시작 시각은 스냅샷 `createdAt`을 FDH-260 카드와 같은 상대 시각 표기(`Intl.RelativeTimeFormat`, 표시 언어)로 `roomModal.started`에 넣는다. null 표시·범위 표기는 FDH-260 로비 카드와 같다 — 작품명은 FDH-260 `useAnimeTitle`로 고르고(두 언어 null이면 「작품 정보 없음」, 완료 화면 2d 요약도 같다), 회차 번호 null은 「회차 정보 없음」, 방장 닉네임 null은 「방장 …」 조각째 비운다.
- 방장 표기: 닉네임만 보인다(Figma 4a 「방장 유하」 — FDH-260 로비 카드·메인 블록과 같다). 스냅샷의 `nicknameCode`는 받지만 방 모달에 쓰지 않는다.
- `cowatchJoin`: 마운트 때 한 번 읽어 컴포넌트 state로 옮기고 `navigate({ replace: true, state })`로 그 키만 뺀다. 그래서 새로고침·뒤로·앞으로 오면 4a·3a로 연다. `outcome`별로 `done` → 3e, `expired` → 활성화 만료 상태, `rejected` → `errorType`의 §3.2 화면이다.
- 닫기(Esc · 4a·3e 「목록으로」 · 3a~3c 「취소」 · 3d·4b·방 정보 실패의 「같이보기 목록으로」): `cowatchFromLobby`가 있으면 뒤로 가기, 없으면 지금 로비 search를 유지한 `/cowatch`로 replace(`resetScroll: false`). 방 모달에는 닫기(X) 버튼을 두지 않는다(Figma 3a~4b) — `Dialog`의 기본 닫기 버튼을 끄고, Esc 닫기는 키보드 사용자를 위해 둔다. 입력이 있는 모달이라 Astryx `Dialog` `purpose="form"`(배경 클릭으로 닫히지 않음).

### 3.7 로그인 복귀·만들기 모달 자리·입력값

- 로그인 복귀: 걷기 전 모양을 되살리되 `report` 맥락은 빼고 `to`만 둔다 — `sessionStorage` `yris.loginReturn`, `{v:1, to, savedAt}`, 수명 10분, 앱 내부 경로만, 읽으면 지움. 소비는 `__root`의 `useLoginReturn` 한 곳이고 조건은 로그인 확정 ∧ `auth` search param 없음 ∧ 가입 퍼널 닫힘, `auth=error`면 지우기만 한다. 이동은 `navigate({ href: 기록의 to, replace: true })`로 라우터의 search 파서를 거친다. 대상은 참여 → `/cowatch/rooms/{id}`, 방 만들기 → `/cowatch?create=1`이다. 같은 기록을 로비 진입 로그인 창(로비 주소 — FDH-260 §3.2, FDH-28 SD-2) · 가이드 스크롤 로그인 창(회차 주소 — FDH-28 SD-1) · 가이드 챗봇 패널 「로그인」(회차 주소 — SPEC-FDH-12-fe-panel)도 남긴다. 스위치가 꺼져 있으면 `/cowatch`로 시작하는 기록은 지우기만 하고 이동하지 않는다. 가이드 기록은 스위치와 상관없이 이동한다.
- 로그인 창 문구: `auth-modal-store.open`에 선택 인자 `{context}`를 더하고 `AuthModal` Default 상태에서만 제목·부제를 그 맥락의 문구로 바꾼다. 맥락은 `cowatch`(1h 문구 — 이 문서)·`cowatchLobby`(로비 진입 로그인 창 — FDH-260 §3.7, FDH-28 SD-2)·`guide`(가이드 스크롤 로그인 창 — FDH-28 SD-1 · 가이드 챗봇 패널 「로그인」 — SPEC-FDH-12-fe-panel)다. 맥락으로 연 창이 로그인 없이 닫히면 스토어가 복귀 기록을 지운다. 방 모달 라우트·만들기 모달 자리는 `cowatch` 맥락 창의 닫힘만 보고 주소를 정리한다(`/cowatch` replace · `create` replace 제거).
- 만들기 모달 자리: 로비 컴포넌트 안에서 `create`를 보는 자리이고 스위치가 켜져 있을 때만 그린다. 세션 미확정이면 보류(확인·조회 없음), 확정 뒤 로그인이면 모달을 연다. 비회원이면 모달을 그리지 않고 로그인 창과 복귀 기록 `/cowatch?create=1`을 남긴다. 로비의 「방 만들기」 버튼은 로그인 사용자면 `create: 1`로 push 이동하며(`resetScroll: false`) `cowatchFromLobby: true`를 싣고, 비회원이면 이동 없이 로그인 창과 기록만 남긴다.
- 만들기 모달 닫기(X·Esc·취소): `cowatchFromLobby`가 있으면 뒤로 가기, 없으면(새로고침·W11·복귀) `create`를 replace로 뺀다(`resetScroll: false`).
- 만들기 입력값: `sessionStorage` `yris.cowatchCreateDraft`, `{v:1, cowatchTitleId, animeTitle{ko, en}, startCowatchEpisodeId, endCowatchEpisodeId, title, visibility}` — 비밀번호는 담지 않고, 기본 제목·기본 범위(§3.3)도 담지 않는다(손대지 않은 제목은 빈 값, 회차는 null). 복원한 작품명도 `useAnimeTitle`로 고른다(단건). 입력이 바뀔 때마다 쓰고 모달이 열릴 때 복원한다. 시즌 칸은 복원한 회차가 속한 시즌으로 채운다. 복원한 회차가 작품 상세에 없거나 `OK`가 아니면 그 회차 칸만 비운다(시즌 칸은 첫 시즌). 복원한 작품의 상세가 404면 §3.3 작품 행대로 작품과 회차 범위를 풀고 방 제목·방 종류는 둔다. 생성 성공·X·Esc·취소·로그아웃에 지우고, W10·W10b 이동·새로고침·브라우저 뒤로 가기로 닫힘에는 남긴다. 형식이 깨졌으면 지우고 빈 폼. 저장소 접근 예외는 삼킨다.
- 작품 심기: `lib/cowatch-create-draft.ts`의 `seedCreateDraft(cowatchTitleId, animeTitle)`. 보관본의 `cowatchTitleId`가 같으면 아무것도 하지 않고, 아니면 `{cowatchTitleId, animeTitle, startCowatchEpisodeId: null, endCowatchEpisodeId: null, title: '', visibility: 'PUBLIC'}`로 쓴다. 로비 동작 모듈의 `create` 동작이 선택 인자 `anime: {cowatchTitleId, title}`를 받으면 여는 길(로그인 사용자는 `create: 1` 이동, 비회원은 로그인 창과 기록) 전에 부른다. 보관본은 로그인 창을 로그인 없이 닫아도 지우지 않는다(위 지우는 때 그대로). 분석 이벤트는 「방 만들기」와 같다(SD-21).
- `clearLocalSession`이 두 키를 명시로 지운다 — 접두 일괄 삭제는 localStorage만 훑는다(`session.ts`에 남은 주석 자리).

### 3.8 FDH-234 화면 스텁 (계약 4-3 ⑤)

W10(설치 안내)·W10b(PC 크롬 계열 아님)·W12(끝난 방)의 경로와 전달 인자는 [미정 — B(FDH-234) 문서가 정한 경로로 둔다]. 그전 임시 값은 `/cowatch/install?room={id}|create=1&reason=missing|update|reload` · `/cowatch/unsupported?room={id}|create=1` · `/cowatch/ended?room={id}`이고, 로비 레이아웃 밖 라우트(`cowatch_.install.tsx` 식)다. 경로 조립은 `lib/cowatch-handoff-routes.ts` 한 곳에 둔다. 각 스텁은 `beforeLoad` 첫 줄에 방 모달과 같은 스위치 redirect를 두고, 제목·한 줄 안내·받은 인자 한 줄(방 ID 또는 「만들던 방」, 사유)·「같이보기 목록으로」 링크만 둔다. W10 사유가 `reload`면 한 줄 안내 자리에 `cowatch.stub.reload`를 보인다(새로고침 버튼 같은 실제 화면은 FDH-234). 레포 스텁 표기(`// STUB(FDH-234): … · 회수조건: …`)를 단다.

### 3.9 문구 (ko 정본 · en 초안, 번들 `cowatch.*`·`auth.login.cowatch.*`)

Figma에 같은 자리의 문구가 있으면 CodeGen이 대조하고, 다르면 Figma 값으로 이 표를 먼저 고친다. 예외는 확정 정책과 어긋나는 시안 문구다 — 2f 상한 문구는 방장 방 상한 1에 맞춘 이 표 값을 쓴다(§6). 방제는 번역하지 않고, 작품명은 FDH-260 선택 함수가 두 언어 중 고른다. 로비 카드 문구(`cowatch.room.*`)와 로비 진입 로그인 창 문구(`auth.login.cowatchLobby.*`)는 FDH-260 표를 쓴다.

| 키 | ko | en |
|---|---|---|
| `cowatch.create.title` / `.submit` / `.cancel` | 방 만들기 / 방 만들기 / 취소 | Create a room / Create room / Cancel |
| `cowatch.create.anime.label` / `.choose` / `.placeholder` | 작품 / 작품 선택 / 작품 이름 찾기 | Anime / Choose an anime / Find an anime |
| `cowatch.create.anime.guide` / `.noGuide` / `.guideHint` | 가이드 있음 / 가이드 없음 / 스포일러 가리기와 챗봇을 쓸 수 있어요 | Guide / No guide / Spoiler masking and the chatbot are available |
| `cowatch.create.anime.notice` / `.noticeRequest` | 같이보기를 지원하는 작품만 보여드려요. / 찾는 작품이 없다면 고객센터에서 작품 추가를 요청해 주세요. | Only anime that support Watch Together are shown. / If you can't find one, ask Support to add it. |
| `cowatch.create.anime.empty` / `.error` | 찾는 작품이 없어요 / 작품 목록을 불러오지 못했어요 | No anime found / Couldn't load anime |
| `cowatch.create.anime.removed` | 지원 목록에서 빠진 작품이에요 | This anime is no longer available for Watch Together |
| `cowatch.create.range.label` / `.hint` | 보는 범위 / 넷플릭스 링크가 있는 회차만 고를 수 있어요. | Episodes / Only episodes with a Netflix link can be selected. |
| `cowatch.create.range.season` / `.episode` | 시즌 {{season}} / {{episode}}화 | Season {{season}} / Ep. {{episode}} |
| `cowatch.create.range.from` / `.to` (자리는 §3.11 보는 범위 행 — ko는 칸 뒤, en은 칸 앞) | 부터 / 까지 | From / to |
| `cowatch.create.range.startSeason` / `.startEpisode` / `.endSeason` / `.endEpisode` (네 칸의 접근 이름) | 시작 시즌 / 시작 회차 / 끝 시즌 / 끝 회차 | First season / First episode / Last season / Last episode |
| `cowatch.create.range.reversed` / `.error` | 끝나는 회차는 시작 회차와 같거나 뒤여야 해요. / 회차 정보를 불러오지 못했어요 | The last episode must be the same as or after the first. / Couldn't load episodes |
| `cowatch.create.roomTitle.label` / `.rejected` | 방 제목 / 사용할 수 없는 표현이 있어요. 제목을 바꿔 주세요. | Room title / This title contains words that aren't allowed. Please change it. |
| `cowatch.create.roomTitle.default` (방 제목 기본값, §3.3) | {{nickname}}의 방 | {{nickname}}'s room |
| `cowatch.create.visibility.label` / `.public` / `.publicHint` | 방 종류 / 공개 / 목록에 보이고 누구나 들어와요 | Room type / Public / Listed in the lobby, and anyone can join |
| `cowatch.create.visibility.private` / `.privateHint` | 비번방 / 목록에는 보이고, 비밀번호를 아는 사람만 들어와요 | Private / Listed in the lobby, but only people with the password can join |
| `cowatch.create.password.label` / `.rule` | 비밀번호 / 영문·숫자 4~20자, 대소문자를 구분해요. 방 링크와 함께 알려 주세요. | Password / 4–20 letters or numbers, case-sensitive. Share it along with the room link. |
| `cowatch.create.hostEndNotice` | 방장도 방을 직접 끝낼 수는 없어요. 끝나는 회차까지 다 보면 방이 닫혀요. | Even the host can't end the room. It closes after the last episode is watched. |
| `cowatch.create.limit` | 이미 방장인 방이 있어요. 그 방이 끝나면 새로 만들 수 있어요 | You're already hosting a room. You can create a new one after it ends. |
| `cowatch.create.animeUnavailable` | 고른 작품이나 회차를 지금은 쓸 수 없어요. 다시 골라 주세요 | That anime or episode isn't available right now. Please choose again. |
| `cowatch.create.done.title` / `.enter` / `.toList` | 방이 만들어졌어요 / 방 입장하기 / 목록으로 | Your room is ready / Enter room / Back to list |
| `cowatch.create.done.lead` | 이제 넷플릭스로 가서 같이 봐요 | Now head to Netflix and watch together |
| `cowatch.create.done.public` / `.private` (요약의 방 종류) | 공개방 / 비번방 | Public room / Private room |
| `cowatch.create.done.stepEnter` / `.stepShare` / `.stepEmpty` | 「방 입장하기」를 누르면 넷플릭스 탭과 사이드 패널이 열려요. / 방 링크를 친구에게 보내 주세요. 비번방이면 비밀번호도 함께요. / 아무도 들어오지 않고 60초가 지나면 방이 닫혀요. | Click "Enter room" to open a Netflix tab and the side panel. / Send the room link to your friends, and the password too for a private room. / The room closes if no one joins within 60 seconds. |
| `cowatch.create.done.copy` / `.copied` / `.copyFailed` | 링크 복사 / 링크를 복사했어요 / 복사하지 못했어요. 주소를 직접 복사해 주세요 | Copy link / Link copied / Couldn't copy. Please copy the address yourself. |
| `cowatch.create.done.address` (주소 입력의 접근 이름 — 화면에 보이지 않음) | 방 주소 | Room address |
| `cowatch.join.privateTitle` / `.privateHint` / `.password` | 비번방이에요 / 방장에게 받은 비밀번호를 넣으면 들어갈 수 있어요. / 비밀번호 | This room is private / Enter the password from the host to join. / Password |
| `cowatch.join.cancel` | 취소 | Cancel |
| `cowatch.join.wrong` | 비밀번호가 맞지 않아요. 대소문자를 확인해 주세요. | Wrong password. Check upper and lower case. |
| `cowatch.join.tooMany` | 비밀번호를 [비공개]번 틀렸어요. [비공개] 뒤에 다시 시도할 수 있어요. | You entered the wrong password [비공개] times. You can try again in [비공개]. |
| `cowatch.join.kicked` / `.kickedHint` / `.kickedSuggest` | 이 방에서 내보내졌어요 / 방장이 내보낸 방에는 방이 끝날 때까지 다시 들어갈 수 없어요. / 같은 작품의 다른 방을 찾아볼까요? | You were removed from this room / You can't rejoin a room the host removed you from until it ends. / Want to find another room for the same anime? |
| `cowatch.roomModal.host` / `.started` | 방장 {{nickname}} / {{ago}} 시작 | Host {{nickname}} / Started {{ago}} |
| `cowatch.roomModal.people_one` / `_other` (3a 요약 — FDH-260 복수형 규칙, 두 언어 같은 키) | {{count}}명 / {{count}}명 | {{count}} person / {{count}} people |
| `cowatch.roomModal.watching` (4a 윗줄, 뒤에 「 · 작품명」) | {{count}}명 시청 중 | {{count}} watching |
| `cowatch.roomModal.joinHint` | 참여하기를 누르면 넷플릭스 탭과 사이드 패널이 열려요. | Click Join to open a Netflix tab and the side panel. |
| `cowatch.roomModal.notFound` / `.notFoundHint` / `.notFoundSuggest` | 이 주소의 방을 찾을 수 없어요 / 링크가 잘못됐거나, 끝난 지 오래된 방이에요. / 지금 열려 있는 방을 둘러보세요. | We couldn't find a room at this address / The link may be wrong, or the room ended a while ago. / Take a look at the rooms open now. |
| `cowatch.roomModal.toList` / `.toLobby` | 목록으로 / 같이보기 목록으로 | Back to list / Back to Watch Together |
| `cowatch.roomModal.error` / `.retry` | 방 정보를 불러오지 못했어요 / 다시 시도 | Couldn't load room / Try again |
| `cowatch.handoff.done` | 넷플릭스 탭과 같이보기 패널이 열려요. 패널이 안 보이면 툴바의 Yris 아이콘을 눌러 주세요. | Netflix and the Watch Together panel are opening. If you don't see the panel, click the Yris icon in the toolbar. |
| `cowatch.handoff.reopen` / `.expired` | 패널 다시 열기 / 넷플릭스에서 열기 | Reopen panel / Open on Netflix |
| `cowatch.error.retryLater` | 잠시 뒤 다시 시도해 주세요 | Please try again in a moment |
| `cowatch.stub.install` / `.unsupported` / `.ended` / `.toList` | 같이보기 확장 프로그램이 필요해요 / PC 크롬에서 참여할 수 있어요 / 끝난 방이에요 / 같이보기 목록으로 | Extension required / Available on desktop Chrome / This room has ended / Back to Watch Together |
| `cowatch.stub.reload` | 페이지를 새로고침해 주세요 | Please refresh the page |
| `cowatch.stub.creatingRoom` / `.reason.missing` / `.reason.update` / `.reason.reload` (스텁 인자 줄 — 방 ID 대신 · W10 사유) | 만들던 방 / 설치 / 업데이트 / 새로고침 | The room you were creating / Install / Update / Refresh |
| `auth.login.cowatch.title` / `.subtitle` | 같이보기는 로그인하고 들어가요 / 로그인하면 누르던 방으로 바로 돌아와요 | Log in to join Watch Together / After you log in, you'll go right back to the room |

### 3.10 포커스·알림

- 입력 오류(2b·2e·3b)와 빠진 작품 안내: 입력란(빠진 작품은 작품 선택 칸, 범위 역전은 끝 시즌·끝 회차 칸)에 `aria-invalid`와 문구를 가리키는 `aria-describedby`, 포커스는 입력란에 둔다.
- 모달 배너(2f·일반 실패·3c): `role="alert"`. 3c는 입력란을 막기 전에 포커스를 배너로 옮긴다. 일반 실패(입장·만들기 모두 — 400·500·네트워크 오류·재발급 뒤 다시 온 401·만들기 409 진행 중)와 만들기 요청이 낸 2f(409 방장 상한)·범위 오류(422)도 포커스를 그 배너로 옮긴다 — 요청 중 비활성이 된 버튼이 포커스를 잃어 body로 빠지지 않게. 모달이 뜨자마자 참여 목록으로 보이는 2f는 요청 결과가 아니라 포커스를 옮기지 않는다. 금칙어 거절(방 제목 칸)·빠진 작품(작품 칸)처럼 칸이 포커스를 받는 실패는 그 칸이 우선한다.
- 누르면 사라지는 「다시 시도」(작품 목록·작품 상세·메인 같이보기 블록)는 누르는 순간 포커스를 각각 작품 검색 입력·「보는 범위」 칸 묶음(이름 달린 그룹)·블록 영역으로 옮긴다.
- 방 제목·비밀번호 칸(만들기·입장)에서 한글 입력기 조합을 끝내는 Enter(`isComposing` 또는 keyCode 229)는 폼을 제출하지 않는다. 조합이 끝난 Enter는 제출한다.
- 가운데 정렬 상태(3d·4b·방 정보 실패): 상태 제목을 `Dialog` 이름으로, 설명을 `aria-describedby`로 잇는다. 모달 안에서 이 상태로 바뀌면(3d 거절 등) 포커스를 주 버튼으로 옮긴다.
- 방 모달은 아이콘 닫기 버튼이 없으므로 Esc와 화면의 텍스트 버튼이 닫기 수단이다(§3.6). 칸 라벨을 숨긴 컴포넌트(시즌·회차 선택, 3a 비밀번호)는 `aria-label`로 이름을 준다.
- 3e·활성화 만료로 바뀌면 포커스를 새 주 버튼(「패널 다시 열기」·「넷플릭스에서 열기」)으로 옮긴다.

### 3.11 화면 모양 (Figma 252)

값의 정본은 Figma다. 색·글자는 시안이 쓰는 변수·글자 스타일 이름으로 적는다(코드 값은 `styles.css`의 같은 이름 변수 — design-system §2). 변수가 없는 값은 수치(px)로 적는다.

프레임 지도 — fileKey `<redacted>`, 페이지 `3362:13609`:

| 화면 | 프레임 | 모달 노드 | 모달 폭 |
|---|---|---|---|
| 2a 공개방 입력 | `3362:14061` | `3362:14093` | 560 |
| 2b 비번방·범위 역전 | `3362:14140` | `3362:14172` | 560 |
| 2c 링크 없는 회차 | `3362:14226` | `3362:14258`(회차 드롭다운 `3362:14305`) | 560 |
| 2d 완료 | `3372:3173` | `3372:3214` | 560 |
| 2e 금칙어 | `3372:2404` | `3372:2445` | 560 |
| 2f 방장 상한 | `3372:2787` | `3372:2828` | 560 |
| 2g 작품 선택 열림 | `3388:4769` | `3388:4810`(드롭다운 `3388:5134`) | 560 |
| 3a 비번방 | `3362:14321` | `3362:14353` | 420 |
| 3b 비밀번호 틀림 | `3373:3395` | `3373:3436` | 420 |
| 3c 시도 제한 | `3373:3726` | `3373:3767` | 420 |
| 3d 강퇴 | `3373:4060` | `3373:4101` | 420 |
| 4a 공개방 주소 진입 | `3374:3921` | `3374:3962` | 420 |
| 4b 없는 방 | `3388:4430` | `3388:4471` | 420 |
| 메모 「주소 진입의 나머지 상태」 | `3374:4271` | — | — |
| 인터랙션 스펙 2a·2d·3a·4a | `3381:4472`·`3381:4490`·`3381:4508`·`3381:4526` | — | — |

3e 인계 완료·활성화 만료·방 정보 실패는 시안이 없다. 아래 규칙으로 그리고 시안 추가를 §6에 적는다.

공통:

| 대상 | 모양 |
|---|---|
| 모달 틀 | Astryx `Dialog`. 폭은 만들기·완료 560, 방 모달(3a~4b·3e·방 정보 실패) 420. 모서리 `--radius-container`(16), 그림자 0 8 32 rgba(0,0,0,.16), 배경 `--color-background-surface`. 안쪽 여백은 만들기·완료 위 28·옆 28·아래 24, 방 모달 사방 28. 칸 사이 간격은 만들기·완료 20, 4a 12, 3a~3c 14 |
| 모달 제목 | 만들기·완료만 둔다 — `Heading/H1`(24 Bold) `--color-text-primary`, 오른쪽 닫기(X) 아이콘 20. 방 모달은 제목 줄과 닫기(X)가 없고 머리는 화면별 표를 따른다 |
| 칸 라벨 | 모든 칸이 `Heading/H4`(14 Bold) `--color-text-primary` 한 가지다. 라벨과 입력 사이 8. Astryx `Selector` 같은 컴포넌트의 자체 라벨은 숨기고(시각 라벨 없음) `aria-label`로 이름을 준다 — 한 칸에 두 모양의 라벨이 보이지 않게 한다 |
| 입력·선택 상자 | 텍스트 입력(방 제목·비밀번호) 높이 48, 선택 상자(작품·시즌·회차) 높이 44(`--size-element-xl`). 모서리 `--radius-element`(12), 테두리 1 `--color-border`, 배경 `--color-background-surface`, 글자 `Body/Default`(14 Medium) `--color-text-primary`, 자리표시자 `--color-text-secondary`. 옆 여백은 텍스트 입력 16, 선택 상자 왼쪽 14·오른쪽 12(▾ 아이콘 16). 오류면 테두리 1.5 `--color-error`이고 포커스 중에도 유지한다 |
| 보조·오류 문구 | `Body/Supporting`(12 Medium). 보조는 `--color-text-secondary`, 오류는 `--color-error`(범위 역전 문구만 Bold) |
| 배너(2f·3c·일반 실패) | 배경 `--color-brand-coral-soft`, 글자 `--color-brand-coral` 13 Medium, 테두리 없음, 모서리 `--radius-element`, 여백 옆 14·위아래 12. 자리는 만들기 모달이면 제목 바로 아래, 방 모달이면 방 요약 바로 아래 |
| 드롭다운(작품·시즌·회차) | 패널 여백 8, 모서리 `--radius-element`, 그림자 0 4 16 rgba(0,0,0,.12). 항목 여백 옆 12·위아래 10, 글자 14·줄 높이 18(항목 사이 간격 없음 — 한 줄 38). 회차 목록은 폭 240으로 칸 왼쪽 끝에서 연다. 고른 항목은 배경 `--color-background-body` + Bold + 오른쪽 ✓ |
| 버튼 | 높이 44, 모서리 `--radius-element`. 주 버튼은 배경 `--color-accent`·글자 `--color-text-on-accent`, 보조 버튼은 배경 `--color-background-surface` + 테두리 1 `--color-border`·글자 `--color-text-primary`. 비활성은 불투명도 40%(시안 Button 컴포넌트 규칙). 글자 크기와 줄 배치는 화면별 표 |

화면별:

| 화면 | 모양 |
|---|---|
| 만들기(2a~2g) 순서 | 제목 → (2f·일반 실패 배너) → 작품 → 보는 범위 → 방 제목 → 방 종류 → (비번방이면) 비밀번호 → 방장 종료 안내(`hostEndNotice`, 12 보조색) → 버튼 줄 |
| 작품 칸 | 닫힌 칸은 선택 상자(고른 작품명 + ▾, 안 골랐으면 `anime.choose`). 누르면 칸 아래에 드롭다운이 열린다: 맨 위 검색 입력(높이 40, 배경 `--color-background-body`, 테두리 없음, 돋보기 아이콘, 자리표시자 `anime.placeholder`, 열 때 포커스) → 작품 목록 → 맨 아래 지원 작품 안내 두 줄(`anime.notice`·`anime.noticeRequest`, 12 보조색). 항목 오른쪽 가이드 태그는 알약형(`--radius-full`)·12 Medium·여백 8/2 — 「가이드 있음」은 배경 `--color-background-surface` + 테두리 `--color-border`, 「가이드 없음」은 배경 `--color-background-body` + 글자 `--color-text-secondary`. 고른 작품의 `animeId`가 있으면 닫힌 칸 아래에 「가이드 있음」 태그 + `anime.guideHint`(12 보조색, 간격 6)를 두고, 없으면 아무것도 두지 않는다. 지원 작품 안내는 닫힌 칸 아래에 두지 않는다 |
| 보는 범위 | 한 줄에 시작 시즌(폭 104)·시작 회차(88)·「부터」·끝 시즌(104)·끝 회차(88)·「까지」, 간격 8. 「부터」·「까지」는 14 Medium 보조색. 영어 화면은 두 낱말을 각 칸 묶음 앞에 둔다(「From」·시작 시즌·시작 회차·「to」·끝 시즌·끝 회차) — 영어 어순이 「From A to B」라 칸 뒤에 두면 문장이 안 된다. 그 아래 `range.hint`(12 보조색) — 범위가 역전되면 그 자리에 `range.reversed`가 대신 나오고 끝 시즌·끝 회차 칸이 오류 테두리다. 시즌 항목은 「시즌 n」, 회차 항목은 「n화」뿐이다. 링크 없는 회차는 오른쪽에 `range.noLink`(12)를 두고 항목 전체를 불투명도 60%로 비활성 |
| 방 종류 | 카드 두 개가 나란히(남은 폭 반씩, 간격 8). 카드는 테두리 1 `--color-border`, 모서리 12, 여백 옆 16·위아래 14, 라디오 20 + (제목 14 Bold / 설명 12 보조색, 간격 2), 라디오와 글 사이 12. 고른 카드는 테두리 2 `--color-accent`, 라디오 안쪽 테두리 6 `--color-accent`. Astryx `RadioList`로 이 모양이 안 나오면 `fieldset`(legend = 칸 라벨) 안의 네이티브 `input type="radio"`를 카드로 감싼다 가장 긴 낱말이 들어가지 않는 폭(320 등)에서는 두 카드를 위아래로 쌓는다(390에서는 나란하다) |
| 만들기 버튼 줄 | 오른쪽 정렬, 폭은 내용만큼, 간격 8: 「취소」(보조) + 「방 만들기」(주). 글자 `Body/Large`(17 Medium), 옆 여백 16 |
| 2d 완료 | 제목 + X → 가운데 정렬 체크 아이콘 44(`--color-success` — 시안은 변수 없는 초록) + `done.lead`(14 보조색) → 요약 상자(배경 `--color-background-body`, 모서리 12, 여백 16/14, 줄 간격 6: 방 제목 15 Bold / 「작품 · 범위 · 공개방·비번방」 12 보조색 한 줄) → 안내 세 줄(`done.stepEnter`·`.stepShare`·`.stepEmpty`, 13 보조색, 줄머리 「·」) → 주소 상자(라벨 없음, 테두리 1 `--color-border`, 모서리 10, 여백 12/10: 읽기 전용 주소 입력 13 + 오른쪽 「링크 복사」 칩 — 배경 `--color-background-body`, 모서리 `--radius-inner`(8), 12 Bold, 여백 10/6). 주소가 읽기 전용 입력이라 복사 실패 때 전체 선택(§3.5)이 그대로 된다 → 복사 안내 줄 자리 28(`done.copied`·`.copyFailed`, 14 보조색, 위 4 — 비어 있어도 자리를 둬 문구가 떠도 모달이 움직이지 않는다) → 버튼 줄(오른쪽 정렬, 「목록으로」 보조 + 「방 입장하기」 주, 14 Bold). 「목록으로」는 X와 같은 닫기다 |
| 3a~3c 비번방 | 머리는 가운데 정렬: 자물쇠 배지(지름 56, 배경 `--color-background-body`, 아이콘 24) → `join.privateTitle`(`Heading/H3` 17 Bold) → `join.privateHint`(14 Medium 보조색). → 요약 상자(배경 `--color-background-body`, 모서리 12, 여백 16/12: 방 제목 14 Bold / 「작품 · 범위 · n명」 12 보조색) → (3c 배너) → 비밀번호 입력(보이는 라벨 없음, 자리표시자와 `aria-label`은 `join.password`, 높이 48) → (3b 오류 문구) → 버튼 줄: 「취소」(보조) + 「참여하기」(주)가 반씩, `Body/Large`(17 Medium). 3c 동안 입력(불투명도 42%)과 「참여하기」를 막고, 막기 전에 친 값은 그대로 둔다(현행 유지) |
| 4a 공개방 | 윗줄: LIVE 태그(배경 `--color-brand-coral-soft`, 점 6 + 「LIVE」 11 Bold `--color-brand-coral`, 모서리 6, 여백 7/2) + 「n명 시청 중 · 작품명」(`roomModal.watching` + 「 · 」 + 작품명, 13 Medium 보조색). → 방 제목 18 Bold. → 회차 줄: 「지금 n화」 칩(배경 `--color-accent`, 12 Bold `--color-text-on-accent`, 모서리 6, 여백 8/3) + 「범위 · 방장 {닉네임} · {시작 시각} 시작」(13 보조색). → `roomModal.joinHint`(12 보조색). → 버튼 줄: 「목록으로」(보조, 폭은 내용만큼) + 「참여하기」(주, 남은 폭), 14 Bold |
| 3e 인계 완료·활성화 만료 | 4a 틀을 그대로 쓴다. 윗줄·방 제목·회차 줄은 4a와 같고, 4a 안내 자리에 `handoff.done`(3e)을 둔다. 3e 버튼 줄은 「목록으로」(보조, 폭은 내용만큼) + 「패널 다시 열기」(주, 남은 폭). 활성화 만료는 안내 없이 주 버튼 「넷플릭스에서 열기」 하나다(현행 유지) |
| 3d·4b·방 정보 실패 | 제목 줄·방 요약 없이 가운데 정렬: 아이콘 44 → 제목 18 Bold → 설명 두 줄 13 보조색 → 버튼(폭은 내용만큼·좌우 여백 20, 14 Bold). 3d는 금지 아이콘(`--color-error`) · `join.kicked` · `join.kickedHint`/`.kickedSuggest` · 주 버튼 `roomModal.toLobby`. 4b는 돋보기(−) 아이콘(`--color-border-emphasized`) · `roomModal.notFound` · `.notFoundHint`/`.notFoundSuggest` · 주 버튼 `roomModal.toLobby`. 방 정보 실패는 4b 틀에 경고 아이콘 · `roomModal.error` · 설명 없음 · 주 버튼 `roomModal.retry` + 보조 버튼 `roomModal.toLobby`. `toLobby`는 닫기와 같은 이동이다(§3.6) |

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 공개방 생성 | A1 시즌 2 1화~12화, 「3기 정주행」, 공개, 확장 준비됨 | POST 본문 `cowatchTitleId: 17`·`episodeRange: {startCowatchEpisodeId: 4127, endCowatchEpisodeId: 4138}`, `joinCode` 키 없음, 2d(요약 「… · 공개방」·안내 세 줄·주소·링크 복사·방 입장하기) | FR-1, US-1-1 |
| 2 | 비번방 생성 | 비번방, 비밀번호 「Abc123」 | 입력란이 평문(`type="text"`), 본문 `joinCode: "Abc123"`, 2d에 비밀번호 없음 | FR-1, FR-3, US-3-1 |
| 3 | 공개로 전환 | 비밀번호 입력 뒤 공개로 바꿔 생성 | 본문에 `joinCode` 키 없음 | FR-1 |
| 4 | 비밀번호 형식 | 「abc 12」·「ab1」·21자·「비번12」 / 4자·20자 | 규칙 안내·버튼 비활성·POST 0회 / 활성 | FR-3, US-3-2 |
| 5 | 비밀번호 누락 | 비번방 선택, 빈 칸 | 버튼 비활성, POST 0회 | FR-1, US-1-5 |
| 6 | 방 제목 경계 | 이모지 섞인 50 코드 포인트 / 51 / 공백만 / 줄바꿈 포함 / 「  정주행  」 | 통과 / 비활성 / 비활성 / 비활성 / 본문 「정주행」 | FR-1 |
| 7 | 범위 | 시작 > 종료 / 시작 = 종료 / 시즌 걸침(`server.use` 두 시즌 작품) | 인라인 오류·비활성 / 통과 / 통과 | FR-1, US-1-2 |
| 8 | 링크 없는 회차 | A2 / `server.use` 두 시즌 작품에서 시즌 1이 전부 `MISSING` | 회차 목록이 1화·3화뿐(2화 없음), 「넷플릭스 링크 준비 중」 문구 없음 / 시즌 목록이 시즌 2뿐이고 기본 범위는 시즌 2 | FR-1 |
| 9 | 회차 표시 범위 | A1 회차 목록 | 항목에 시즌·회차 번호만, `netflixUrl`·`netflixVideoId` 문자열이 화면에 없음 | NFR-5 |
| 10 | 작품 자동완성 | 빈 검색어·공백만 / 「진격」 입력 / 목록 끝 스크롤(`server.use`로 21건) | `query` 없이 `page=1` 요청, A1 → A2 순(가이드 있는 작품 먼저), A1 「가이드 있음」·A2 「가이드 없음」 태그 / 300ms 뒤 `query=진격`·`page=1` 요청 1회, A1만 / `page=2` 요청 1회, 작품 요청에 `Authorization` 없음 | FR-1 |
| 11 | 금칙어 | 생성 422 `room-title-rejected` | 방 제목 칸 아래 2e, 입력란 `aria-invalid`·포커스, 입력 유지 | FR-1, US-1-3 |
| 12 | 상한 미리 확인 | 참여 목록에 `me.isHost: true` 방 | 창이 뜨자 2f, 버튼 비활성, POST 0회 | FR-1, US-1-4 |
| 13 | 상한 제출 | 참여 목록 빈 배열, 생성 409 `host-room-limit-reached` | 2f | FR-1, US-1-4 |
| 14 | 참여 목록 실패 | 참여 목록 500 | 배너 없음, 생성 진행 | FR-1 |
| 15 | 생성 진행 중 | 생성 409 `room-creation-in-progress` | 재시도 배너, 버튼 재활성 | FR-1 |
| 16 | 서버 작품·범위 거절 | 생성 422 `anime-not-supported` → 상세 재요청 404 `cowatch-title-not-found` / 422 `episode-range-invalid` → 재요청 200(종료 회차가 `MISSING`으로 바뀜) | 배너, 작품 선택·회차 범위 빔, 작품 칸 아래 「지원 목록에서 빠진 작품이에요」 / 배너, 종료 회차 칸만 빔 | FR-1, US-1-2 |
| 17 | 생성 일반 실패 | 400 `invalid-request` / 500 / 네트워크 단절 | 일반 배너, 입력 유지, 버튼 재활성 | FR-1 |
| 18 | 생성 중복 클릭 | 응답 지연 중 두 번 클릭 | POST 1회, 요청 중 버튼 비활성 | FR-1, ARCH §5.5 |
| 19 | 생성 뒤 로비 | 생성 성공 → 2d 닫기 | 로비 첫 페이지 재요청 1회(MSW 요청 수), 새 방 카드가 목록에 보임 | FR-1 |
| 20 | 2d 방 입장하기 | 생성 성공 뒤 클릭 → 3e 닫기 | 입장 요청 0회, `open-room {roomId, ottUrl: null}` 1회, 방 주소로 이동해 3e / `/cowatch`, 만들기 모달 없음 | FR-6, US-1-1 |
| 21 | 링크 복사 | 2d 링크 복사 / `userEvent.setup()` 뒤 `navigator.clipboard.writeText` 거부 주입 | 클립보드에 `origin + /cowatch/rooms/{id}`, 비밀번호 없음 / 「복사하지 못했어요」 안내, 주소 입력란 전체 선택(`selectionStart` 0 ~ 끝) | FR-5, SD-2 |
| 22 | 만들기 확장 없음 | 확인 무응답 1초, 「방 만들기」 | POST 0회, W10(만들던 방·`missing`), 입력값 남음 | FR-6 |
| 23 | 설치 뒤 이어 하기 | 입력값이 남은 채 `/cowatch?create=1` / 복원한 종료 회차가 상세에 없음 / 저장 값 형식 깨짐 | 비밀번호 빼고 모든 칸 복원 / 그 칸만 빔 / 빈 폼(방 제목은 기본값), 키 삭제 | FR-6 |
| 24 | 입력값 수명 | 새로고침 / 생성 성공·닫기·로그아웃 뒤 / `vi.spyOn(Storage.prototype, 'setItem'·'getItem')`이 던짐 | 복원 / 키 없음 / 폼 정상 동작 | FR-6, C-4 |
| 25 | 공개방 참여 | 로비 R1 카드(로비는 `useExtensionProbe` 사용) 참여하기 | 입장 본문 `{}`, `open-room {R1, sync.ott.url}` 1회, 방 주소 3e | FR-2, FR-6, US-2-1, US-5-3 |
| 26 | 비번방 참여 | R2 모달 「482913」 | 입장 `{joinCode: "482913"}`(문자열), `open-room` 1회, 추가 클릭 없음 | FR-2, FR-6, US-3-3 |
| 27 | 비밀번호 틀림 | 비밀번호 「Abc123」 방(`server.use`)에 「abc123」, 403 `join-condition-failed` | 3b, 입력란 `aria-invalid`·포커스, 입력값 유지, `open-room` 0회 | FR-2, US-3-3 |
| 28 | 형식 틀림 입장 | 3a에 「ab1」 | 입장 요청 0회, 3b | FR-3 |
| 29 | 비번방 재참여 | 참여자(`me` 있음)인 비번방 주소 | 3a가 비밀번호를 묻는다 | FR-2, US-2-2, SD-2 |
| 30 | 공개방 재참여 | 참여 중인 R1 | 참여 표시 없음, 같은 흐름 | FR-5, US-5-1 |
| 31 | 시도 초과 | 429 `join-attempts-exceeded`, `retryAfterMs: 5000` / `retryAfterMs` 없음 | 3c(`role=alert`에 포커스), 입력·버튼 비활성, 5초 뒤 재활성 / [비공개]초 뒤 재활성 | FR-3, US-3-4 |
| 32 | 강퇴된 방 | 모달에서 403 `kicked` | 3d 전용 상태(방 요약·「참여하기」 없음, 「같이보기 목록으로」에 포커스), `open-room` 0회 | FR-2, US-2-3 |
| 33 | 끝난 방 참여 | 409 `room-ended` | W12(방 ID), `open-room` 0회 | FR-2, US-2-3 |
| 34 | 없는 방 참여 | 모달에서 404 `room-not-found` | 4b | FR-2 |
| 35 | 입장 네트워크 실패 | 모달에서 네트워크 단절 / 500 | 일반 배너, 입력 유지 | FR-2 |
| 36 | 입장 중복 클릭 | 응답 지연 중 두 번 | 입장 요청 1회 | FR-2, ARCH §5.5 |
| 37 | 확장 없음 | `chrome.runtime` 없음 / `lastError` / 1초 무응답 | 입장 0회, W10(방 ID·`missing`) — 앞의 둘은 1초를 기다리지 않음 | FR-6, US-2-1 |
| 38 | 규약 버전 다름 | 웹 규약 1에 `protocolVersion: 2` / 응답 모양 다름 | 통과 — 입장 1회·`open-room` 1회(차이 1은 호환) / 입장 0회, W10(`update`) | FR-6, FDH-234 SD-11 |
| 39 | PC 크롬 계열 아님 | `userAgentData` 없음 / `mobile: true` | 확인 메시지 0회, 입장 0회, W10b | FR-6 |
| 39b | PC 엣지·PC 웨일 | brands `Chromium`·`Microsoft Edge` / `Chromium`·`Whale`, `mobile: false`, 확장 있음 | 둘 다 확인 메시지를 보냄(0회 아님), W10b로 가지 않음, 입장 요청 1회, `/cowatch/rooms/{id}`로 이동 | FR-6 |
| 40 | 확인 진행 중 클릭 | 모달이 뜬 직후 클릭(응답 800ms) / 그 대기 중 두 번 클릭 | 응답 뒤 판정, `open-room` 1회 / 입장 1회, `open-room` 1회 | FR-6 |
| 41 | 활성화 만료 | 보낼 때 `userActivation.isActive` 거짓 | `open-room` 0회, 「넷플릭스에서 열기」에 포커스, 누르면 1회 후 3e | FR-6, ARCH §7 |
| 42 | 활성화 API 없음 | `navigator.userActivation` 없음 | 그대로 보냄 | FR-6 |
| 43 | 패널 다시 열기 | 3e에서 클릭 | 같은 `{roomId, ottUrl}` 재전송 | FR-6 |
| 44 | 활성화 소비 금지 | 25·26·20 흐름 | `window.open`·`navigator.clipboard` 호출 0회 | FR-6, SD-14 |
| 45 | 확장 ID 비어 있음 | `lib/cowatch-launch.ts`를 `vi.mock`(`importOriginal`로 나머지 유지)해 `COWATCH_EXTENSION_ID`를 빈 값으로(FDH-260 배선 — define 상수라 `vi.stubEnv`는 듣지 않는다) | `missing` → W10 | FR-6 |
| 46 | 공개방 주소 | 로그인, `/cowatch/rooms/R1`(시각 고정, `createdAt` 12분 전) | 로비 위 4a(「n명 시청 중 · 진격의 거인」·방 제목·「지금 5화」 칩·범위·방장 「민우」(`#`·코드 없음)·「12분 전 시작」), 닫기(X) 버튼 없음, 입장 요청 0회 | FR-5, US-5-2 |
| 47 | 비번방 주소 | R2 비참여자 스냅샷(`hostVersion`·`me`·`sync`·`subscribe` null) | 파싱 성공, 3a, 요약에 회차 범위·인원 보임, 방장·「지금 n화」 없음 | FR-5, SD-13 |
| 48 | 끝난 방 주소 | R3 / 404 | W12로 replace / 단건 요청 1회(재시도 없음) 뒤 4b | FR-5, US-5-2 |
| 49 | 형식 틀린 ID | `/cowatch/rooms/abc` | 단건 요청 0회, 4b | FR-5 |
| 50 | null 표시 | `host.nickname: null` / `anime.title` 두 언어 null·회차 `season`·`episode` null / `nicknameCode: null` | 방장 자리 비움 / 「작품 정보 없음」·「회차 정보 없음」 / 닉네임만(`nicknameCode`가 있을 때와 같다) | FR-5 |
| 51 | 강퇴자 주소 진입 | 단건 200, 입장 403 `kicked` | 모달 → 참여하기 → 3d | FR-5, US-5-2 |
| 52 | 모달 닫기 | 로비 카드로 연 모달 / 주소 직접 진입 모달 | 뒤로 가기로 로비(조건 유지) / `/cowatch` replace | FR-5 |
| 53 | 직접 진입 새로고침 | 로그인 사용자가 방 주소 새로고침 / 3e로 연 방 주소를 새로고침 | 로그인 창 없이 모달 / 4a(3e 아님) | FR-5, FR-11 |
| 54 | 알 수 없는 상태 | 스냅샷 `status: "PAUSED"`, 모르는 필드 동봉 | 파싱 성공, 모달 안 실패 화면 | 계약 1-2 |
| 55 | 비회원 참여하기 | 진입 로그인 창을 닫은 뒤 로비 공개 카드 → 로그인 창 닫기 | 단건·입장 요청 0회, 1h 문구 로그인 창, 기록 `/cowatch/rooms/R1` / 기록 없음, 로비 그대로 | FR-11, US-2-4 |
| 56 | 비회원 방 만들기 | 진입 로그인 창을 닫은 뒤 방 만들기 → 로그인 창 닫기 | 만들기 모달 없음, 로그인 창, 기록 `/cowatch?create=1` / 기록 없음, 주소에 `create` 없음 | FR-11 |
| 57 | 비회원 주소 진입 | `/cowatch/rooms/R1` → 로그인 창 닫기 | 단건 요청 0회 / `/cowatch` replace, 기록 없음. 진입 로그인 창은 들어올 때도 닫힌 뒤에도 뜨지 않음(FDH-260 케이스 80) | FR-11 |
| 58 | 로그인 복귀 | 기록 `/cowatch/rooms/R1` / 기록 `/cowatch?create=1`, 착지(메인)에서 로그인 확정 | `/cowatch/rooms/R1`로 replace, 모달, 입장 요청 0회 / `/cowatch?create=1`로 replace, 만들기 모달 열림 | FR-11, US-2-4 |
| 59 | 복귀 보류 | `auth` param 있음 / 가입 퍼널 진행 중 | 이동 없음, 닫힌 뒤 이동 | FR-11 |
| 60 | 기록 무효 | 11분 지남 / `//evil.com` / 깨진 JSON / `auth=error` | 이동 없음, 기록 삭제 | FR-11 |
| 61 | 로그아웃 정리 | 기록·입력값 있는 채 로그아웃 | 두 `sessionStorage` 키 없음 | C-4 |
| 62 | cowatch 요청 형태 | 생성·입장·단건·참여 목록 | 요청 오리진이 cowatch 주소, `Authorization` 있음, `credentials: 'omit'` | FR-11, ARCH §6 D-1 |
| 63 | 401 복구 | 입장 401 `unauthenticated` → 재발급 성공 / 재발급 거절 / 단건 401 → 재발급 거절 / 참여 목록 401 → 재발급 거절 | core `/auth/refresh` 1회 후 재시도 성공 / 로그인 창 + 기록 / 모달 없음, 로그인 창 + 기록 `/cowatch/rooms/R1` / 만들기 모달 닫힘, 로그인 창 + 기록 `/cowatch?create=1` | FR-11 |
| 64 | 오류 봉투 | 429 본문 `retryAfterMs: 5000`(스키마 유닛) | 파싱 결과에 `retryAfterMs` 남음 | FR-3 |
| 65 | 비밀번호 비노출 | 2·26·27 흐름 | 콘솔 호출 인자·`sessionStorage`·주소·history state에 비밀번호 문자열 없음 | FR-3, NFR-2 |
| 66 | 스텁 페이지 | W10(`room`·`reason=update`)·W10b(`create=1`)·W12 경로 직접 진입 | 안내 한 줄, 인자 줄에 방 ID·「업데이트」 / 「만들던 방」 / 방 ID, 목록 링크 | FR-6 |
| 70 | 공개 스위치 꺼짐 | `isCowatchEnabled()` 거짓, `/cowatch/rooms/R1`·`/cowatch?create=1`·스텁 경로·복귀 기록 `/cowatch/rooms/R1` | 준비중 페이지만(방 주소·스텁 경로는 `/cowatch`로 replace), 모달 없음, cowatch 요청·확인 메시지 0회, 복귀 이동 없음 | ARCH §11 |
| 71 | 메인 카드 링크 | 메인 블록 큰 카드 본문(「참여하기」 밖) 클릭 | 방 주소로 이동해 4a, 입장 요청 0회 | FR-5 |
| 72 | 로비 비번 카드 | 로그인, `/cowatch?sort=created_at_desc`에서 R2 카드 참여하기 → 뒤로 가기 | 입장 요청 0회, `/cowatch/rooms/R2?sort=created_at_desc`에 3a / 로비(조건 유지) | FR-2, US-3-3, SD-13 |
| 73 | W11 호출 | `join(…, 'external')` 공개방 / 비번방 | 입장 1회·`open-room` 1회·방 주소 3e / 입장 0회·방 주소 3a | FR-2, FR-6, US-5-3 |
| 74 | 카드 입장 거절 | 로비 R1 카드, 입장 403 `kicked` / 404 / 500 / 활성화 만료 | 방 주소로 이동해 3d / 4b / 4a 위 일반 배너 / 「넷플릭스에서 열기」, 넷 다 그 시점 `open-room` 0회 | FR-2, FR-6, US-2-3 |
| 75 | 모달 뒤 로비 | `/cowatch?visibility=public&sort=created_at_desc`에서 R1 카드로 모달을 연 채 / 같은 로비에서 「방 만들기」로 만들기 모달을 연 채 | 둘 다 주소에 로비 search 유지, 로비 목록 재요청 0회, 창 `scrollTo` 호출 0회(인자 무관) | FR-5 |
| 76 | 링크 미리 로드 | 비회원, 라우터 `defaultPreload: 'intent'`, 메인 블록 큰 카드 hover | 로그인 창 0회, 복귀 기록 없음, 단건 요청 0회 | FR-11 |
| 77 | 만들기 직접 진입 세션 | 세션 미확정 채 `/cowatch?create=1` → 로그인으로 확정 / 비회원으로 확정 → 로그인 창 닫기 | 확정 전 모달·확인·참여 목록 요청 0회 → 모달 / 로그인 창·기록 `/cowatch?create=1`, 모달 없음 → `create` 빠짐(replace), 기록 없음 | FR-11 |
| 78 | 참여 목록 새로 받기 | 2f를 본 뒤 창을 닫고, 참여 목록에서 그 방이 빠진 뒤 60초 안에 다시 엶 | 참여 목록 재요청 1회, 2f 없음 | FR-1, US-1-4 |
| 79 | 작품 조회 상태 | 자동완성 목록 500 / 0건 / 작품 상세 500 | 드롭다운 안 실패 줄 + 「다시 시도」 / 「찾는 작품이 없어요」 / 회차 칸 아래 실패 줄, 「방 만들기」 비활성 | FR-1 |
| 80 | 응답 전 떠남 | 입장 응답 지연 중 Esc로 방 모달 닫기 / 생성 응답 지연 중 만들기 모달 X | `open-room` 0회, 방 주소 이동 없음 / 2d 없음 | FR-6 |
| 81 | 만들기 모달 닫기 | 로비 「방 만들기」로 연 모달 X / 브라우저 뒤로 가기 | `/cowatch`(한 칸 뒤), 입력값 삭제 / 모달 닫힘, 다시 열면 입력값 복원 | FR-1 |
| 82 | 잘못된 `create` | `/cowatch?create=2`·`create=abc` | 만들기 모달 없음, 로비 정상 | FR-1 |
| 83 | 단건 오류 격리 | 로그인, 단건 500 → 「다시 시도」 | 모달 안 실패 화면, 로비 카드 그대로 / 단건 재요청 | FR-5 |
| 84 | 작품명 언어 | en 화면에서 방 모달 요약·자동완성 항목·고른 작품·2d 요약 / `en`이 null인 작품 / 입력값 복원 뒤 표시 언어를 ko로 변경 | `en` 값 / `ko` 값 / 복원된 작품명이 요청 없이 `ko` 값으로 바뀜 | FR-1, FR-5 |
| 85 | 빠진 작품 | A1을 고른 뒤 상세 404 `cowatch-title-not-found` / 입력값(A1·방 제목·공개)이 남은 채 로그인 복귀로 `/cowatch?create=1`, 상세 404 / 이어서 A2를 고름 | 작품 선택·회차 범위 빔, 작품 칸 아래 「지원 목록에서 빠진 작품이에요」, 작품 선택 칸 `aria-invalid`·포커스, 「방 만들기」 비활성 / 같음, 방 제목·방 종류는 복원됨, 저장본의 작품·회차 칸 비움 / 안내 사라짐, A2 회차 목록 | FR-1, FR-6, FR-11 |
| 86 | 규약 차이 판정 | `checkProtocol` 유닛 — 웹 규약 3에 확장 1 / 2·3·4 / 5, 웹 규약 1에 확장 0 / −1 | `outdated` / `ready` / `web-outdated`, `ready` / `outdated` | FR-6, FDH-234 SD-11 |
| 87 | 웹이 뒤처진 규약 | 웹 규약 1, `protocolVersion: 3` — 로비 R1 「참여하기」 / 만들기 모달 「방 만들기」 | 입장 0회, W10(방 ID·`reload`), 스텁에 「페이지를 새로고침해 주세요」 / POST 0회, W10(만들던 방·`reload`), 입력값 남음 | FR-6, FDH-234 US-7-4 |
| 88 | 작품 검색어 길이 | 작품 검색 입력에 101자 타이핑 / 101자 붙여넣기 / 이모지 60개 붙여넣기 | 입력값 100자, 300ms 뒤 `query` 100자 요청 1회, 400 없음 / 같음 / 입력값 UTF-16 100 단위(이모지 50개), 400 없음 | FR-1, FDH-264 §2 |
| 89 | 비번방 빈 값 | 3a 빈 입력 | 「참여하기」 활성, 누르면 입장 요청 0회, 3b(입력란 `aria-invalid`·포커스) | FR-3 |
| 90 | 시즌·회차 네 칸 | A1 고름 / `server.use` 두 시즌 작품에서 시작 시즌을 시즌 2로 바꿈 / 입력값(시작 4127·끝 4130) 복원 | 두 시즌 칸 「시즌 2」, 회차 칸 「1화」·「12화」(기본값 — 90a), 네 칸 접근 이름 「시작 시즌」·「시작 회차」·「끝 시즌」·「끝 회차」 / 시작 회차 칸 빔, 시작 회차 드롭다운에 시즌 2 회차만 / 시즌 칸 「시즌 2」·회차 칸 「1화」·「4화」 | FR-1, US-1-2 |
| 90a | 보는 범위 기본값 | `server.use` 두 시즌 작품(시즌 1 1~12화, 시즌 2 1~12화, 시즌 2 11·12화 `MISSING`)을 고름 / 이어서 끝 시즌을 시즌 1로 바꿈 / A2를 고름 / 모든 회차가 `MISSING`인 작품 / 입력값(시작 4127·끝 4130) 복원 / 작품만 든 보관본(로비 작품 칸에서 심은 경우)으로 엶 | 시작 「시즌 1」·「1화」, 끝 「시즌 2」·「10화」, 「방 만들기」 활성, 그대로 만들면 본문 범위가 시즌 1 1화~시즌 2 10화이고 제목은 기본 제목 / 끝 회차 칸 빔(다시 채우지 않음), 시작은 그대로 / 1화~3화(2화 `MISSING`은 범위 안에 두되 끝은 3화) / 시즌·회차 칸 모두 빔, 「방 만들기」 비활성 / 4127~4130 그대로 / 「시즌 2」 1화~12화, 방 제목 기본값 | FR-1, US-1-2 |
| 90b | 방 제목 기본값 | 닉네임 「민우」로 모달을 엶 / en 화면 / 보관본 제목 「3기 정주행」 복원 / 제목을 다 지움 / 지운 채 닫고(새로고침) 다시 엶 / 닉네임이 빈 값 / 프로필 응답이 모달을 연 뒤 도착 | 「민우의 방」, 보관본 제목은 빈 값·회차는 null(작품을 고른 뒤에도), 끝 회차를 고르면 그 회차만 보관 / 「민우's room」 / 「3기 정주행」 / 빈 칸 유지, 「방 만들기」 비활성 / 「민우의 방」 / 빈 칸 / 도착한 때 「민우의 방」 | FR-1 |
| 90c | 보낸 값 굳히기 | A1을 고르고 기본 범위 그대로 「방 만들기」 → 422 `episode-range-invalid` → 다시 받은 상세에서 12화 `MISSING` | 끝 회차 칸 빔(11화로 옮겨 가지 않음), 시작 1화 그대로, 「방 만들기」 비활성, 생성 요청 1회 | FR-1, US-1-2 |
| 90d | 같은 작품 다시 고름 | A1에서 3화~5화를 고른 뒤 작품 칸에서 A1을 다시 고름 | 3화~5화 그대로 | FR-1 |
| 91 | 방 모달 닫기 수단 | 4a·3a·4b에서 Esc / 3a 「취소」 / 4b 「같이보기 목록으로」 | 세 모달 모두 아이콘 닫기 버튼 없음, 케이스 52와 같은 이동 / 같음 / 같음 | FR-5 |
| 92 | 고른 작품 아래 줄 | A1 고름 / A2 고름 / 드롭다운 열기 | 작품 칸 아래 「가이드 있음」·「스포일러 가리기와 챗봇을 쓸 수 있어요」 / 아래 줄 없음 / 드롭다운 맨 위 검색 입력(자리표시자 「작품 이름 찾기」)에 포커스, 맨 아래 지원 작품 안내 두 줄, 닫힌 칸 아래에는 안내 없음 | FR-1 |
| 93 | 메인 블록 참여 | 로그인, 블록 1위가 R1인 메인에서 큰 카드 「참여하기」 / md 미만 모양 카드 전체 버튼 / 비회원이 큰 카드 「참여하기」 → 로그인 창 닫기 / 입장 응답 지연 중 두 번 클릭 | 입장 본문 `{}`·`open-room {R1, sync.ott.url}` 1회·방 주소 3e(로비 search·`cowatchFromLobby` 없음), 3e 「목록으로」는 `/cowatch` replace / 같음(`userAgentData` 지원 브라우저 주입), 주입이 없으면 입장 0회·W10b / 단건·입장 요청 0회, 1h 문구 로그인 창, 기록 `/cowatch/rooms/R1` → 기록 없음, 메인 그대로 / 입장 1회, 요청 중 버튼 비활성 | FR-2, FR-6, FR-11, US-2-4 |
| 94 | 메인 블록 확장 확인 | 세션 미확정 채 메인 진입 → 확정, 블록 공개방 5개 / 블록 0개 / 블록 응답 지연 중 / 블록 500 → 「다시 시도」로 공개방 5개 | 확인 메시지(`ping`)가 세션 확정·방 카드 표시 뒤 1회, 「참여하기」 때 추가 확인 없이 들고 있던 결과로 판정 / 블록이 사라진 뒤에도 0회 / 스켈레톤 동안 0회, 카드가 뜨면 1회 / 오류 표시 동안 0회, 카드가 뜨면 1회 | FR-6, SD-14 |
| 95 | 영어 범위 줄 | 표시 언어 영어, 만들기 모달에서 A1 고름 | 보는 범위 줄 순서가 「From」·시작 시즌·시작 회차·「to」·끝 시즌·끝 회차 / 한국어면 시작 두 칸·「부터」·끝 두 칸·「까지」 | FR-1 |
| 96 | 작품을 골라 둔 만들기 | 로그인, 보관본 없음, 로비 작품 칸에서 A1 누름 / 보관본이 A1(제목 「3기 정주행」)인 채 A1 누름 / 보관본이 A2인 채 A1 누름 | 만들기 모달 작품 칸 A1·회차·방 제목 빔·공개 / 작품 A1·방 제목 「3기 정주행」 그대로 / 작품 A1·방 제목 빔 | FR-1, SD-21 |
| 97 | 비회원 작품 고른 만들기 | 비로그인, 작품 칸에서 A1 누름 → 로그인 → 복귀 / 로그인 창을 로그인 없이 닫음 → 로그인 뒤 「방 만들기」 | 1h 로그인 창·기록 `/cowatch?create=1`·보관본 A1 → 복귀 뒤 만들기 모달 작품 A1 / 기록 없음, 보관본 A1이 남아 만들기 모달 작품 A1 | FR-11, SD-21 |
| 67 | E2E 공개방 참여 | 가짜 확장 주입, 로그인 → 로비 R1 참여하기 | 넘김 기록 1건, 3e | FR-2, FR-6 |
| 68 | E2E 방 만들기 | 가짜 확장, 작품·범위·제목 입력 → 방 만들기 → 방 입장하기 → 닫기 | 2d → 3e → `/cowatch`(만들기 모달 없음) | FR-1, FR-6 |
| 69 | E2E 비번방 | R2 주소 → 틀린 비밀번호 → 맞는 비밀번호 | 3b → 3e | FR-2, FR-3 |

테스트 층: 1~63·65·66·70~85·87~97은 `renderApp` 통합 테스트다(96·97은 FDH-260 작품 칸을 거치므로 `routes/cowatch-title-shelf.test.tsx`와 함께 본다). 목은 §3.1 목 규칙이고 오류는 `server.use`로 만든다. 가짜 확장은 `window.chrome.runtime.sendMessage` 전역 주입, 활성화·브라우저 판별은 `navigator.userActivation`·`navigator.userAgentData` 주입, 1초·300ms·3c 타이머는 `vi.useFakeTimers`로 한다. 73은 `useRoomJoin`을 부르는 시험용 라우트를 둔 통합 테스트, 76은 `defaultPreload: 'intent'`를 켠 라우터로 만든다(`renderApp` 기본 라우터는 preload를 켜지 않는다). 64·86과 확인·넘김 함수·방 제목·비밀번호 검증·login-return 파서·입력값 파서는 유닛이다. 67~69는 dev 서버(MSW) 위 Playwright E2E이고, `page.addInitScript`로 `chrome.runtime.sendMessage`와 `navigator.userAgentData`(brands에 `Google Chrome`, `mobile: false` — 번들 Chromium에는 없다)를 함께 심는다. 목 dev의 가짜 확장(§3.4)은 `chrome.runtime`이 이미 있으면 물러나 E2E 주입이 이긴다.

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 서버 데이터는 TanStack Query만 든다. 확인 결과·인계 상태·3c 타이머·진행 중 플래그는 컴포넌트 state, 만들기 입력값은 폼 state와 `sessionStorage` 사본이다. history state는 이동 사이의 한 번짜리 전달(`cowatchJoin`)과 로비에서 열었다는 표시(`cowatchFromLobby`)만 싣는다.
- 방 모달: 로딩 → {4a | 3a | 4b | W12 이동 | 실패} → 참여하기(진행 중) → {3b | 3c | 3d | 4b | W10 | W10b | W12 | 일반 배너 | 인계 완료 3e | 활성화 만료} → 활성화 만료에서 클릭 → 3e. 3c는 `retryAfterMs` 뒤 3a로 돌아간다.
- 로비 카드: 공개방 참여하기(진행 중) → {W10 | W10b | W12 | 로그인 창 | 방 주소 모달의 3e·활성화 만료·3d·4b·일반 배너}. 비번방 참여하기 → 방 주소 모달 3a.
- 메인 블록 카드: 로비 공개방 카드와 같다. 방 주소 이동에 로비 search와 `cowatchFromLobby`가 없어, 방 모달을 닫으면 `/cowatch`로 간다.
- 만들기 모달: (세션 미확정이면 보류) → 입력 → (2f면 잠금) → 요청 중 → {2d | 2e | 2f | 배너} → 2d에서 방 입장하기 → 방 주소 3e(또는 활성화 만료).
- 트랜잭션 경계: 해당 없음 — 판정은 서버 몫(room-core·private-room).

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- FDH-260(web-lobby, 이 PR보다 먼저 머지): 부모 라우트 `<Outlet />`·`validateSearch`, 래퍼 대상 인자, 환경 변수와 dev 서버·E2E·배포 주입(고정 테스트 확장 ID 포함), 공용 목 고정 데이터 모듈(LIVE 30개, 공개방 25개 이상), 공개 스위치 `isCowatchEnabled()`. 이 PR이 FDH-260 §7의 STUB ①(카드·버튼 동작 공용 핸들러 — 로비 카드·메인 블록 「참여하기」·md 미만 메인 카드)·②(로비·메인 블록 마운트 때 확장 확인 훅)·③(메인 블록 카드 본문 링크)을 걷는다. 작품명 표시는 FDH-260의 `lib/anime-title.ts`를 쓴다. 공용 핸들러는 「참여하기」에 `useRoomJoin().join(방 요약, 부른 자리가 로비면 'lobby' · 메인이면 'external')`를, 「방 만들기」·「첫 방 만들기」에 §3.7의 버튼 동작을 부른다.
- room-core·private-room·FDH-228: 생성·입장·단건·참여 목록과 슬러그. 비번방 흐름은 FDH-224 배포 전엔 MSW로만 검증한다(계약 9-1 「단독 검증 완료」).
- FDH-234(B): 확장의 ping 응답·`open-room` 처리(넷플릭스 탭과 그 탭의 패널), W10·W10b·W11·W12 화면과 경로(§3.8)는 B 문서가 정한다, 규약 버전 규칙은 FDH-234 SD-11을 §3.4에 반영했다, 크롬 제스처 실측(ARCH §7). FDH-234 SD-12의 「지금 업데이트」(웹이 확장에 업데이트를 요청하는 일)는 계약 4-3에 없는 새 메시지라 이 SPEC 범위 밖이다 — 메시지 모양과 소유(웹 W10 화면인지 확장인지)를 B와 합의해야 한다. W11 「이 방으로 입장」은 방 `visibility`와 함께 `useRoomJoin().join(…, 'external')`을 부른다. 넘김은 FDH-234 구현과 통합 검증한다(ARCH §11).
- FDH-230(B 작품 조회): 작품 목록·상세 REST(계약 6-1 — `page` 1부터 20개 고정, 검색어가 없으면 가이드 있는 작품 먼저 그다음 작품명 순, 두 언어 작품명 검색, 없는 작품 상세는 404 `cowatch-title-not-found`, 목록 실패는 일반 오류). B의 확장 ID 전달(계약 1-5 확인 요청): 개발·스토어 두 값 → 빌드 환경별 값. 검색어는 앞뒤 공백을 뺀 코드 포인트로 100자를 넘으면 400이라(FDH-264 §2) 웹이 입력을 100자로 막는다(§3.3). 목 고정 데이터는 계약 8-1 값(A1 우리 회차 `episodeId` 5127~5138, A2 회차 3 `runtimeSec` null)을 따른다.
- FDH-262(core-profiles): `nicknameCode` 형식(`#` 없는 숫자 6자리, `#`는 코드를 보이는 화면이 붙인다 — 계약 2-3·4-1). 방 모달은 코드를 보이지 않는다(§3.6).
- FDH-28(인증 FE) 소유 코드 변경: `auth-modal-store`·`AuthModal` 문구 맥락, `__root`의 복귀 훅, `clearLocalSession` 정리 — FDH-28 문서 역반영 대상으로 보고한다.
- 계약: 4-2 단건 가림 필드와 4-3 ①(런타임 부재·`lastError`는 즉시 미설치, 지원 브라우저 아님 → W10b, 허용 범위는 FDH-234 SD-4)·③(`open-room`은 응답 없는 발송, 같은 방 재전송은 확장이 멱등 처리)은 계약에 있다. 방 스냅샷·생성 본문의 작품·회차 모양은 계약 1-1·6-1을 따른다(작품은 `cowatchTitleId`, 회차 참조는 `{cowatchEpisodeId, season, episode}`). 계약 4-3 ①·②는 FDH-234 SD-11 규칙(차이 1 이하 통과, 확장이 두 단계 이상 뒤처지면 업데이트 필요, 웹이 두 단계 이상 뒤처지면 새로고침 필요 — 둘 다 W10)을 싣고 있고 §3.4가 그대로 따른다. W10·W10b·W12 경로와 인자는 B(FDH-234) 문서가 정하면 이 문서의 `[미정]`에 반영한다.
- Figma 252 역류 보고(Figma 수정 필요):
  - 2f 문구: 시안 「방장인 방이 이미 2개 열려 있어요. 하나가 끝나면 새 방을 만들 수 있어요.」는 확정 정책(방장 방 상한 1)과 어긋난다. SPEC은 상한 1 문구(`cowatch.create.limit`)를 쓴다.
  - 3e 인계 완료·활성화 만료 상태 추가: 4a 틀(윗줄·방 제목·회차 줄·가로 버튼 줄) 위에 §3.11대로.
  - 방 정보 실패 상태 추가: 4b 틀 위에 §3.11대로.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 스키마(`cowatch.ts` 가산·`problem-detail.ts`의 `retryAfterMs`·슬러그)와 api 짝, MSW 핸들러(공용 목 모듈 읽기·목 규칙), `test/setup.ts` 가산  (→FR-1, FR-2, FR-3)
- [ ] 2. `lib/cowatch-extension.ts`·`useExtensionProbe`·목 dev 가짜 확장  (→FR-6)
- [ ] ✅ 체크포인트: 케이스 64·86, 확인·넘김 함수 유닛(무응답·`lastError`·버전·브라우저 판별·활성화)
- [ ] 3. 로그인 복귀 되살리기(`href` 이동·스위치)·로그인 창 문구 맥락·`clearLocalSession` 정리  (→FR-11)
- [ ] 4. `useRoomJoin`·`HandoffPanel`·`HistoryState` 가산·방 모달 라우트(`errorComponent` 포함)·비밀번호 모달·포커스 규칙  (→FR-2, FR-3, FR-5, FR-6)
- [ ] ✅ 체크포인트: 방 주소 직접 진입으로 성립하는 케이스 — 26~32·34~36·40~43·46·47·49~51·53·54·57·59·60·73·83·89·91, 그리고 52(직접 진입 모달)·62(입장·단건)·63(앞의 셋)·65(26·27 흐름)
- [ ] 5. 만들기 모달(입력·자동완성·범위·조회 상태·2f·2d)·모달 자리·입력값 보관·로비 `create` 쿼리 키  (→FR-1, FR-3, FR-6)
- [ ] 6. FDH-234 화면 스텁 셋과 경로 모듈, FDH-260 STUB ①~③ 회수·공개 스위치 연결  (→FR-5, FR-6)
- [ ] ✅ 체크포인트: 로비 카드·만들기 모달·W10·W10b·W12 이동이 있어야 성립하는 케이스 — 25·33·37~39·44·45·48·55·56·58·61·66·70~72·74~76·80·87·88·90·92~95, 그리고 52·62·63·65의 나머지
- [ ] 7. ko·en 문구(§3.9), E2E 3편  (→FR-1, FR-2, FR-6)
- [ ] ✅ 체크포인트: 케이스 1~95 전부. `grep -rn "STUB(FDH-261)" src` 0건, `STUB(FDH-234)`는 이 PR이 스텁 셋에 둔 개수와 같다. lint 경고 수는 참고값으로 PR 본문에 적는다

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 입장 성공 뒤 넘김 전에 방이 끝나거나 강퇴됨 → 웹은 모른다. 확장의 멱등 입장이 거절하고 패널이 알린다(계약 4-3).
- 웹은 인계가 실제로 됐는지 모른다 — 3e의 「패널 다시 열기」가 유일한 재시도 자리다. 새 클릭이라 활성화가 새로 생긴다.
- 확인 뒤 확장을 지움 → 들고 있던 `ready`로 넘겨도 아무 일이 없다. 3e 안내로 수용한다.
- 완료 화면(2d)에서 60초 넘게 머묾 → 빈 방 종료(FDH-253)로 방이 끝났을 수 있다. 웹은 다시 확인하지 않고 넘기며, 거절은 패널이 알린다.
- 만들기 중 다른 탭에서 방을 만듦 → 제출 409가 2f를 띄운다.
- 3c 중 모달을 닫았다 다시 엶 → 타이머가 사라져도 다음 요청이 429를 받아 다시 3c다.
- 3c 문구의 「[비공개]번」·「[비공개]」은 private-room 설정값([비공개] 고정 창·[비공개]회)을 옮긴 고정 문구다. 재활성은 `retryAfterMs`를 따르므로 [비공개]보다 먼저 풀릴 수 있고, 설정을 바꾸면 문구도 함께 바꾼다.
- 방 모달은 커버 없이 그린다(Figma 4a). 커버는 FDH-260의 로비 카드·메인 블록만 그린다.
- 표시 언어의 작품명이 없는 작품은 방 모달·자동완성·완료 화면에서 다른 언어 작품명으로 보인다 — 선택 함수 규칙대로 수용.
- 역류 보고 — 로비 방문 전환율·인계 도달률 계측: PRD §5의 지표를 잴 수단이 ARCH에 없어 분석 이벤트를 두지 않는다. 수단이 정해지면 더한다.
