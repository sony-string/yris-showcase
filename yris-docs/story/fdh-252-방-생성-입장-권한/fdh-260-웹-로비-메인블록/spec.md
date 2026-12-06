# Spec: 같이보기 방 생성·입장·권한 — 웹 로비·메인 블록 (web-lobby)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-252-web-lobby |
| 도메인 | FE (`yris-core-web`) |
| 목적 | 비회원도 보는 같이보기 로비(방 종류 탭·작품 필터·검색·정렬·무한 스크롤)와 메인 같이보기 블록을 만들고, cowatch 주소 변수와 공개 스위치를 배포에 싣는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (Approved) · ARCH-FDH-252 (Approved) · SPEC-FDH-252-lobby (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-22 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「lobby §n」 = [SPEC-FDH-252-lobby](../fdh-227-로비-목록-서버/spec.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html) · FE 규칙 = `context/frontend/`의 conventions·testing·design-system. §4 케이스 표의 `#`는 이 문서 로컬 번호다. 코드 사실은 `yris-core-web` origin/develop 기준이다. 로비 API의 파라미터·응답 규칙은 lobby §3이 정본이고 여기서는 웹이 그것을 어떻게 부르고 그리는지만 적는다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-core-web` 한 PR
  - 로비 `/cowatch` — 방 종류 탭·작품 필터·검색·정렬(주소 쿼리), 커서 무한 스크롤, 로딩·오류·빈 상태, 모바일 안내
  - 메인 같이보기 블록 `CowatchSpotlight` — 공개방 시청자순 상위 5개, 메인 loader가 부트스트랩과 나란히 미리 요청
  - 공용 fetch 래퍼의 대상 인자(core·cowatch), 두 주소 변수(`VITE_COWATCH_API_BASE_URL`·`VITE_COWATCH_EXTENSION_ID`)의 빌드 배선(테스트·dev·E2E·배포)
  - 공개 스위치 — 빌드 상수로 로비·메인 블록을 가리고, 꺼져 있으면 지금의 준비중 페이지·배너가 그대로다
  - 헤더 메뉴명 「같이보기 목록」 → 「같이보기」
  - 로비 진입 로그인 창 — 비회원이 로비에 들어오면 한 번(FDH-28 SD-2)
  - 작품 칸: 조건 없이 열린 방이 0개면 안내 띠와 방을 열 수 있는 작품 칸, 방이 있으면 방 목록 끝에 같은 칸(SD-18·SD-19·SD-21·SD-22), 로비 머리줄 지원 서비스 칩(SD-20)
  - 로비 목 고정 데이터 모듈(FDH-261 핸들러도 읽는다)
- 도메인: FE
- 연결: PRD [FR-4, FR-9(닉네임 표시), FR-12, FR-11(비회원 열람), NFR-5, US-3-5(비번방 카드 표시), US-4] / Architecture [코드 실측 6, §3 Frontend, §5.1 로비 행, §5.5, §6 D-1·D-2, §9 로비 시퀀스, §11] / 장부 [SD-4, SD-9, SD-13, SD-16, SD-17, SD-18~SD-22] · FDH-28 [SD-2] · FDH-230 [SD-43] / 계약 [6-1]
- 이 슬라이스 밖: 방 만들기·참여하기·비밀번호·주소 진입 모달·확장 확인과 넘김·비회원 로그인 복귀(FDH-261 — 이 문서는 버튼 자리와 호출 지점만 둔다) · 로비 API(FDH-227) · 설치 안내 화면(FDH-234) · core 알림 신청 API(FDH-26)

## 2. 동작 명세 (Behavior Spec — EARS)

### 공개 스위치 (→ARCH §11 운영 공개는 253과 함께)
- WHILE 공개 스위치가 꺼져 있으면, THE SYSTEM SHALL `/cowatch`에 지금의 준비중 페이지를, 메인에 지금의 준비중 배너를 그리고 cowatch로 요청을 보내지 않는다.
- WHILE 공개 스위치가 켜져 있으면, THE SYSTEM SHALL `/cowatch`에 로비를, 메인 배너 자리에 같이보기 블록을 그린다.

### 목록·조건 (→FR-4, FR-11, US-4-1~4-5)
- WHEN 누구든(로그인 여부 무관) 로비에 들어오면, THE SYSTEM SHALL 주소 쿼리의 조건으로 `GET /v1/visitors/rooms`를 cowatch 주소로 `Authorization`·쿠키 없이 요청해 방 카드를 그린다. 비회원에게 뜨는 진입 로그인 창(아래)과 상관없이 요청하고 그린다.
- WHEN 방 종류 탭·작품·정렬을 바꾸면, THE SYSTEM SHALL 다른 조건을 둔 채 그 값만 주소 쿼리에서 바꾸고(히스토리 추가) 그 조건의 첫 페이지를 요청한다.
- WHEN 검색 입력이 300ms 멈추면, THE SYSTEM SHALL 다른 조건을 둔 채 입력값을 주소 쿼리 `title`로 바꾸고(히스토리 교체) 요청한다. IME 조합 중에는 바꾸지 않고, 빈 값이면 `title`을 뺀다.
- IF 검색어가 앞뒤 공백을 걷고 NFC로 바꾼 뒤 코드 포인트 50자를 넘으면, THEN THE SYSTEM SHALL 주소·요청을 바꾸지 않고 길이 안내를 보인다.
- IF 주소 쿼리 값이 허용값이 아니면, THEN THE SYSTEM SHALL 그 값을 기본값으로 바꿔 요청한다(400이 나가지 않는다).
- THE SYSTEM SHALL 작품 필터 후보를 첫 페이지 응답의 `facets.animes` 순서 그대로 보이고, 후보마다 `animeId`가 null이 아니면 「가이드 있음」, null이면 「가이드 없음」 태그를 붙인다. 방 수는 보이지 않는다.
- WHEN 작품 목록 안의 검색칸에 입력하면, THE SYSTEM SHALL 요청과 주소를 바꾸지 않고 후보를 작품명 부분 일치로 좁힌다. 「작품 전체」는 늘 맨 위에 남긴다.

### 진입 로그인 창 (→FR-11, US-4-1, FDH-28 SD-2)
- WHEN 비회원으로 세션이 확정된 채 로비 `/cowatch`가 그려지면, THE SYSTEM SHALL 로비 문구의 로그인 창을 한 번 열고 로비 주소(조건 쿼리 포함)로 로그인 복귀 기록(FDH-261 §3.7)을 남긴다.
- WHILE 같은 로비가 떠 있으면, THE SYSTEM SHALL 탭·작품·검색·정렬을 바꿔도 창을 다시 열지 않는다. 로비를 떠났다 다시 들어오면 다시 연다.
- IF 방 주소(`/cowatch/rooms/{id}`)나 만들기 주소(`?create=1`)로 들어왔으면, THEN THE SYSTEM SHALL 그 자리의 같이보기 로그인 창(FDH-261)만 두고 로비 창을 열지 않는다. 그 창이 닫혀 로비로 내려와도 열지 않는다.
- IF 동의·오류 착지 모달(`?auth=`)이나 다른 로그인 창이 떠 있으면, THEN THE SYSTEM SHALL 창을 열지 않는다. 공개 스위치가 꺼진 준비중 페이지에서도 열지 않는다.
- WHEN 로그인 없이 창을 닫으면, THE SYSTEM SHALL 복귀 기록을 지우고 로비를 그대로 둔다. 생성·입장에는 로그인이 필요하다(SD-13).
- WHEN 창이 떠 있는 채 로비를 떠나면, THE SYSTEM SHALL 창을 닫는다.

### 작품명·포스터 (→FR-4, FR-12)
- THE SYSTEM SHALL 작품명을 `{ko, en}` 중 표시 언어 값 → 다른 언어 값 → 「작품 정보 없음」 순으로 고르고, 카드·메인 블록·작품 필터 후보가 같은 선택 함수 한 곳을 쓴다.
- WHEN 방 요약의 포스터 주소가 있으면, THE SYSTEM SHALL 로비 카드·순위 행 썸네일의 커버 자리에 `coverAssetUrl`(목록용 16:9)을, 메인 큰 카드·캐러셀 카드에 `bannerAssetUrl`(배너용 5:2 — 배너가 없으면 서버가 목록용 주소를 넣어 준다)을 그린다. 화면은 두 칸 사이를 스스로 대체하지 않는다(FDH-230 SD-25).
- IF 그 자리의 주소가 null이거나 이미지를 불러오지 못하면, THEN THE SYSTEM SHALL 커버 자리에 작품명 자리표시를 그린다.

### 무한 스크롤 (→FR-4, ARCH §5.5, ARCH §6 D-2)
- WHILE 목록 끝 감시 요소가 화면 아래 한 화면 높이 안에 있고 다음 커서가 있고 진행 중인 요청이 없으면, THE SYSTEM SHALL 그 커서로 다음 24개를 요청해 이어 붙인다. 받은 페이지가 비었거나 24개보다 적어도 다음 커서가 있으면 끝이 아니다(lobby §8).
- THE SYSTEM SHALL 이어 붙일 때 이미 보인 `roomId`를 다시 그리지 않는다.
- WHEN 다음 커서가 null이거나 직전 요청의 커서와 같으면, THE SYSTEM SHALL 끝 줄을 보이고 더 요청하지 않는다.
- IF 다음 페이지 요청이 400이면, THEN THE SYSTEM SHALL 그 조건의 목록을 첫 페이지부터 한 번 다시 받는다. 같은 조건에서 다시 400이거나 그 밖의 실패면 받은 카드를 두고 아래에 다시 시도 줄을 보인다.

### 화면 상태 (→FR-4)
- WHEN 첫 진입이거나 탭·작품·정렬이 바뀌어 첫 페이지를 기다리면, THE SYSTEM SHALL 목록 자리에 카드 스켈레톤을 보인다.
- WHEN 검색어만 바뀌어 첫 페이지를 기다리면, THE SYSTEM SHALL 이전 결과를 두고 검색 입력 옆에 진행 표시를 보인다.
- IF 첫 페이지 요청이 실패하면, THEN THE SYSTEM SHALL 목록 자리에만 인라인 오류와 다시 시도를 보이고 검색·탭·작품·정렬은 계속 조작할 수 있게 둔다.
- WHEN 결과가 0개이고 다음 커서가 없으면, THE SYSTEM SHALL 조건이 없을 때 열린 방 없음 안내 띠와 작품 칸(아래 「작품 칸」)을, 검색어가 있을 때 검색 결과 없음 화면(검색 지우기)을, 검색어 없이 탭·작품만 걸려 있을 때 조건 결과 없음 화면(조건 초기화)을 보인다.
- WHEN 검색 결과 없음 화면의 「검색 지우기」를 누르면, THE SYSTEM SHALL 주소 쿼리에서 `title`만 빼고 입력칸을 비운 뒤 입력칸으로 포커스를 옮긴다.
- WHILE 폭이 md(768px) 미만이면, THE SYSTEM SHALL 제목 위에 PC 크롬 안내 띠를 보이고 탭 줄의 「방 만들기」를 그리지 않는다.
- THE SYSTEM SHALL 로비 제목 오른쪽에 지원 서비스 칩 「현재는 넷플릭스만 지원해요」를 모든 폭에서 보인다. 칩은 제목 밖이라 로비 영역 이름은 「같이보기」다(SD-20).

### 작품 칸 (→FR-4, FR-1, SD-18, SD-19, SD-21, SD-22)
- WHEN 조건 없이 결과가 0개이고 다음 커서가 없으면, THE SYSTEM SHALL 열린 방 없음 안내를 한 줄 띠(모니터 아이콘·제목·설명·「첫 방 만들기」)로 보이고, 그 아래에 같이보기 작품 목록 `GET /v1/cowatch/titles` 첫 페이지(계약 6-1)로 작품 칸을 그린다.
- WHILE 작품 목록 첫 페이지를 기다리면, THE SYSTEM SHALL 띠 아래에 작품 칸 스켈레톤(머리 두 줄과 작품 12개 자리)을 보인다.
- IF 작품 목록 첫 페이지 요청이 실패하거나 작품이 0개면, THEN THE SYSTEM SHALL 띠와 작품 칸 없이 흰 상자 안의 열린 방 없음 화면(Figma 1f)을 보인다.
- THE SYSTEM SHALL 작품을 서버 순서대로(가이드 있는 작품 먼저, 그다음 작품명 순 — 계약 6-1) 처음 12개 보이고, 남은 작품이 있으면 목록 아래 가운데에 「{n}개 더 보기」를 둔다. n은 다음에 늘어날 수(최대 12)다.
- WHEN 「더 보기」를 누르면, THE SYSTEM SHALL 12개를 더 보인다. 보여야 할 수가 받아 둔 작품을 넘을 때만 다음 페이지(서버 20개)를 받고, 받는 동안 버튼은 진행 상태다.
- WHEN 마지막 작품까지 보이면, THE SYSTEM SHALL 버튼 자리에 끝 줄 「더 많은 작품을 추가할 예정이에요」를 두고 초점을 새로 보인 첫 작품으로 옮긴다. 처음부터 12개 이하이면 버튼 없이 끝 줄만 둔다.
- IF 다음 페이지 요청이 실패하면, THEN THE SYSTEM SHALL 늘리지 않고 버튼 자리에 「작품을 더 불러오지 못했어요」와 「다시 시도」를 두고 초점을 작품 칸 영역에 둔다. 「다시 시도」는 같은 늘리기를 다시 한다.
- WHEN 작품을 누르면, THE SYSTEM SHALL 그 작품을 골라 둔 채 방 만들기를 연다(FDH-261 §3.7 입력값 보관). 비회원이면 「방 만들기」와 같은 로그인 창과 복귀 기록이다.
- THE SYSTEM SHALL 작품마다 목록용 포스터(`coverAssetUrl`, 없으면 작품명 자리표시)·작품명·이은 가이드 작품이 있을 때만 「가이드 있음」을 보이고, 마우스를 올리거나 키보드 초점이 오면 포스터 위에 「이 작품으로 방 만들기」를 띄운다.
- WHEN 조건 없이 방이 1개 이상이고 방 목록을 끝까지 받았으면(다음 커서 없음), THE SYSTEM SHALL 방 목록과 끝 줄 아래에 구분선을 두고 같은 작품 칸(머리·12개씩 「더 보기」·끝 줄·작품 누름)을 그린다(SD-22).
- WHILE 방 목록에 다음 페이지가 남아 있거나 조건이 걸려 있으면, THE SYSTEM SHALL 방 목록 끝 작품 칸을 그리지 않고 작품 목록도 요청하지 않는다.
- IF 방 목록 끝 작품 칸의 작품 목록이 실패하거나 0개면, THEN THE SYSTEM SHALL 그 자리에 아무것도 그리지 않는다(흰 상자·오류 안내 없음). 기다리는 동안은 작품 칸 스켈레톤이다.

### 메인 블록 (→FR-12, US-4-6, SD-16)
- WHEN 메인 loader가 돌면, THE SYSTEM SHALL 로그인 확인을 기다리지 않고 공개방·시청자순 첫 페이지를 미리 요청한다.
- THE SYSTEM SHALL 그 응답의 앞 5개를 lg(1024px) 이상에서는 큰 카드 + 1~5위 목록, 그보다 좁은 폭에서는 순환 없는 캐러셀로 보인다(SD-16의 1440은 Figma 대표 폭이고 경계는 로비 4열과 같은 lg).
- WHILE 메인 본문이 그려졌는데 블록 응답을 기다리는 동안, THE SYSTEM SHALL 블록 머리와 블록 본문 높이만큼의 스켈레톤으로 블록 자리를 잡아 둔다(FDH-26 메인의 CLS 하드 목표 — 도착 때 끼어들어 아래 이어보기·큐레이션을 밀지 않게).
- IF 블록 요청이 실패하면, THEN THE SYSTEM SHALL 블록 머리 아래 본문 자리에 인라인 오류와 「다시 시도」를 보이고 나머지 메인은 그대로 둔다(FDH-26 큐레이션 섹션과 같은 섹션 단위 격리).
- IF 공개방이 0개면, THEN THE SYSTEM SHALL 블록과 구분선을 모두 그리지 않는다(빈 상태 안내 없음 — FDH-26 빈 섹션 숨김과 같다).
- WHEN 큰 카드나 md 이상 캐러셀 카드의 「참여하기」, 또는 md 미만 캐러셀 카드를 누르면, THE SYSTEM SHALL 로비 공개방 카드 「참여하기」와 같은 공용 참여 동작(FDH-261 — 확장 확인·입장·넘김, 비회원은 로그인 창과 복귀 기록)을 부른다.
- WHEN lg 이상 큰 카드나 md 이상 캐러셀 카드에서 「참여하기」 밖의 카드 본문을 누르면, THE SYSTEM SHALL 입장 요청을 보내지 않고 방 주소 `/cowatch/rooms/{roomId}`로 이동해 방 모달을 연다.
- WHEN 블록이 방 카드를 그리면(메인 본문은 세션 확정 뒤에만 그려진다), THE SYSTEM SHALL 로비와 같은 확장 확인을 한 번 보내 결과를 블록이 떠 있는 동안 들고 있는다.
- IF 공개방이 1개면, THEN THE SYSTEM SHALL lg 이상에서는 순위 목록 없이 큰 카드만, 그보다 좁은 폭에서는 이전·다음 버튼 없이 카드 한 장만 보인다.

### 요청·반출 (→ARCH §3 Frontend, SD-9)
- THE SYSTEM SHALL cowatch 대상 요청을 cowatch 주소로 `credentials: 'omit'`으로 보내고, 로비 요청은 브라우저 HTTP 캐시를 쓰지 않는다(`cache: 'no-cache'`).
- WHEN 인증 cowatch 요청이 401 `unauthenticated`면, THE SYSTEM SHALL core에서 재발급받은 뒤 같은 요청을 cowatch로 한 번 다시 보낸다.
- THE SYSTEM SHALL 검색어·필터 값을 콘솔 관측 로그에 싣지 않는다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 공개 스위치

- `vite.config.ts` `define`에 `__YRIS_COWATCH_ENABLED__: JSON.stringify(mode !== 'production' || process.env.YRIS_COWATCH_ENABLED === 'true')`. dev·dev:live·테스트·E2E는 켜지고, 배포 빌드는 워크플로가 `YRIS_COWATCH_ENABLED`를 `'true'`로 줄 때만 켜진다. 스위치와 두 주소 값(§3.8)을 모두 define 상수로 두는 이유: 스위치는 빌드 모드에 묶인 불리언이고, dev 서버에서 `import.meta.env`의 `VITE_*`가 실리는지는 레포 기록이 엇갈린다(`vite.config.ts` 주석은 라우터 플러그인 치환을 들고 `deploy.yml`은 그 관측을 오진이라 적는다). 그래서 dev에서 동작이 확인된 `__YRIS_MOCKS_ENABLED__`와 같은 길을 쓴다.
- `lib/cowatch-launch.ts` 한 곳만 세 상수를 읽는다 — `isCowatchEnabled()`·`COWATCH_API_BASE_URL`·`COWATCH_EXTENSION_ID`. 테스트는 꺼진 쪽을 이 모듈 `vi.mock`으로 검증하고(네트워크와 무관한 모듈이라 testing.md §3의 허용 범위), `importOriginal`로 두 주소 상수는 살린다.
- 스위치를 읽는 곳: `routes/cowatch.tsx`(로비 ↔ 준비중 페이지, loader 미리 요청), `routes/index.tsx`(블록 ↔ `CowatchBanner`, loader 미리 요청). FDH-261의 라우트·모달도 같은 함수를 읽는다(§6).
- 준비중 페이지·배너·알림 신청 폼과 그 API·스키마·목·문구·테스트는 공개 때 걷는다. 걷는 목록(스위치 상수·분기, `CowatchBanner`·`NotifySignupForm`·`api/notify-signup.ts`·`schemas/notify-signup.ts`·알림 신청 목 핸들러·`cowatch.banner.*`·`cowatch.page.*`·알림 신청 문구, 꺼진 쪽 테스트)은 FDH-253 공개 체크리스트 한 줄로 넘긴다.

### 3.2 라우트·주소 쿼리

`routes/cowatch.tsx`가 로비를 그리고 `<Outlet />`을 둔다(FDH-261의 `/cowatch/rooms/$roomId` 모달이 로비를 다시 마운트하지 않고 얹힌다). `validateSearch`는 Zod, 각 필드 `.optional().catch(undefined)` — 잘못된 값은 조용히 기본값이 된다. FDH-261이 `create` 키를 더한다.

| 쿼리 | 허용값 | API 전송 |
|---|---|---|
| `visibility` | `public`·`private`, 없으면 전체 | `PUBLIC`·`PRIVATE`로 바꿔 보냄(lobby §3.1), 없으면 생략 |
| `cowatchTitleId` | 1 이상 정수(`z.coerce.number().int().positive()`) — 같이보기 작품 ID(계약 1-1). 주소 이름을 API 파라미터와 같게 두어, 방 요약 안의 가이드 연결용 `anime.animeId`와 헷갈리지 않게 한다 | 그대로, 없으면 생략 |
| `title` | 앞뒤 공백 걷기(`trim()`)·NFC 뒤 1~50 코드 포인트(`[...s].length`). 빈 값·초과면 없음 | 걷고 NFC로 바꾼 값 |
| `sort` | `viewer_count_desc`(기본 — 주소에 적지 않음)·`viewer_count_asc`·`created_at_desc` | 항상 명시 |

- loader: `loaderDeps`로 위 네 값을 받고, 스위치가 켜져 있을 때 `queryClient.prefetchInfiniteQuery`를 기다리지 않고 발사만 한다(첫 진입 로딩은 라우터 스피너가 아니라 목록 스켈레톤 — §2). loader는 throw하지 않는다.
- 진입 로그인 창: 로비 컴포넌트가 `routes/-use-lobby-entry-login.ts`의 `useLobbyEntryLogin()`을 부른다. 세션이 처음 확정된 순간 한 번 판정한다(판정 여부는 `useRef` — 조건 변경 이동은 로비를 다시 마운트하지 않는다). 비회원이고 경로가 `/cowatch`이고 `create`·`auth` 쿼리가 없고 손으로 연 로그인 창이 없을 때만 `saveLoginReturn(location.href)` 뒤 `auth-modal-store.open({context: 'cowatchLobby', entry: 'cowatch_lobby'})`를 부른다. 효과 정리에서 `closeIfOpenedBy('cowatchLobby')`로 그 맥락의 창을 닫는다. 라우터가 `defaultPreload: 'intent'`라 링크 hover에도 `beforeLoad`·`loader`가 돌므로 창은 라우트 단계가 아니라 이 훅에서 연다. 로그인 없이 닫힘의 기록 삭제는 `auth-modal-store`가 한다(FDH-261 §3.7). 창 문구는 §3.7, 하단 안내문·링크는 FDH-28 SD-3이다.
- 이동: 모든 조건 변경은 함수형 갱신으로 다른 키를 지킨다 — 탭·작품·정렬은 `navigate({ search: (prev) => ({ ...prev, visibility }) })` 꼴(히스토리 추가), 검색 확정은 `(prev) => ({ ...prev, title })`에 `replace: true`, 지우기(입력 옆 아이콘 버튼과 검색 결과 없음 화면의 「검색 지우기」)는 `(prev) => ({ ...prev, title: undefined })`. 조건 초기화는 `visibility`·`cowatchTitleId`·`title`을 빼고 `sort`는 남긴다.
- 스크롤: `navigate`의 기본값 `resetScroll: true`가 이동마다 창을 맨 위로 올린다(라우터의 `scrollRestoration` 옵션과 상관없이 늘 켜져 있다). 로비의 조건 변경(탭·작품·정렬·검색·지우기·검색 지우기·조건 초기화) 이동에는 `resetScroll: false`를 준다. 탭·작품·정렬을 바꿀 때 목록 머리가 화면 위로 지나가 있으면 그때만 필터 줄이 보이게 목록 머리로 직접 스크롤한다.
- 검색 입력은 작품 목록(`routes/anime.index.tsx`) 선례의 버퍼·디바운스·IME 로직을 따른다 — 로컬 입력 버퍼, 300ms 디바운스, IME 조합 보류. 선례와 다른 점 셋: ① 디바운스 비교는 `normalize(buffer)`(trim → NFC)와 주소 `title`로 하고, 50자를 넘으면 이동하지 않는다. ② 주소가 밖에서 바뀌어(뒤로 가기·조건 초기화) `title !== normalize(buffer)`일 때만 버퍼를 주소 값으로 맞춘다 — 치는 중의 뒤 공백을 지우지 않는다. ③ 마크업은 선례의 네이티브 입력이 아니라 Astryx `TextInput`이다(§3.5).

### 3.3 조회 옵션·래퍼

`api/cowatch-rooms.ts`

| 정의 | 내용 |
|---|---|
| `lobbyRoomsInfiniteQueryOptions(filters)` | 키 `['cowatch-rooms', 'lobby', { visibility, cowatchTitleId, title, sort }]`(기본값 적용 뒤 값). `initialPageParam: null`, `getNextPageParam(last, _, lastParam)` = `last.nextCursor`가 null이거나 `lastParam`과 같으면 `undefined` — 부수효과 없는 순수 함수다(TanStack이 렌더마다 부른다). `staleTime: 30_000`, `retry`는 아래 규칙. 응답은 언어·인증과 무관해 `lang`·인증 세그먼트를 두지 않는다 |
| `cowatchSpotlightQueryOptions()` | 키 `['cowatch-rooms', 'spotlight']`, `visibility=PUBLIC&sort=viewer_count_desc` 첫 페이지, `select`로 `items.slice(0, 5)`, `staleTime: 30_000`, `retry`는 아래 규칙 |
| `fetchLobbyRooms(filters, cursor)` | `apiRequest('/v1/visitors/rooms', { target: 'cowatch', auth: false, cache: 'no-cache', searchParams, signal })` → `lobbyPageSchema.parse`. 응답의 `nextCursor`가 요청 커서와 같으면 여기서 관측 로그 1줄(상태만 — 검색어·필터 값 없음) |

- `retry`: 두 옵션 모두 4xx `ApiError`(`status` 400~499)와 스키마 파싱 실패는 재시도하지 않고, 5xx·`network-error`는 전역 기본처럼 1회 재시도한다 — `(count, error) => !(isApiError(error) && error.status >= 400 && error.status < 500) && !(error instanceof ZodError) && count < 1`. 400은 커서·파라미터가 틀렸다는 뜻이라 다시 보내도 같다(lobby §2).
- FDH-261은 생성 성공 뒤 접두 `['cowatch-rooms']`로 두 쿼리를 함께 무효화한다.
- 스켈레톤·이전 결과 유지 분기: `placeholderData`는 옵션 팩토리가 아니라 로비 컴포넌트가 `useCallback`(의존값 `visibility`·`cowatchTitleId`·`sort`)으로 만들어 넘긴다 — TanStack은 함수 참조가 같으면 직전 placeholder를 다시 쓰기 때문에 조건이 바뀌면 함수도 바뀌어야 한다. 함수는 `prevQuery.queryKey`의 세 값과 지금 세 값이 모두 같을 때만 `prev`를 돌려주고(검색어만 바뀐 경우), 아니면 `undefined` → 스켈레톤.
- 오래된 목록: TanStack 기본대로 30초가 지난 뒤 재마운트·창 복귀 때 받아 둔 페이지를 첫 페이지부터 다시 받는다. 방 모달은 자식 라우트라 로비가 재마운트되지 않는다.

`api/cowatch-titles.ts`(FDH-261 만들기 모달 작품 자동완성과 같은 조회)

- 작품 칸(빈 로비·방 목록 끝)은 `cowatchTitleSearchInfiniteOptions('')`를 그대로 쓴다. 키 `['cowatch-titles', 'search', '']`라 만들기 모달 자동완성의 빈 검색어 목록과 캐시를 나눈다. `GET /v1/cowatch/titles?page=n`(`auth: false`, 페이지 20개 고정), `retry`는 위 규칙(`shouldRetryCowatchQuery`).
- 작품 칸이 `fetchNextPage`를 부르는 때는 「더 보기」로 보여야 할 수가 받아 둔 작품을 넘을 때뿐이다(§2). 다음 페이지는 `page * size < total`일 때만 있다.

`lib/api-client.ts`(FDH-28 소유 파일 — 가산만)

- `ApiRequestOptions`에 `target?: 'core' | 'cowatch'`(기본 core)와 `cache?: RequestCache`를 더한다. `send()`가 target으로 베이스(`API_BASE_URL` / `lib/cowatch-launch.ts`의 `COWATCH_API_BASE_URL`)와 `credentials`(`'include'` / `'omit'`)를 고른다.
- 401 복구는 그대로다 — `refreshSession()`은 늘 core로 가고, 재전송은 같은 `options`(같은 target)로 한다. 소유 주석에 가산 사실을 한 줄 적는다.

### 3.4 응답 스키마 (`schemas/cowatch.ts`)

계약 1-2(닫힌 enum 금지·모르는 필드 무시·없는 값 null)를 따라 `z.object`(비엄격)로 둔다 — core 성공 응답의 `strictObject` 선례와 다르다.

| 스키마 | 필드 |
|---|---|
| `episodeRefSchema` | `cowatchEpisodeId` 필수(같이보기 회차 ID), `season`·`episode` nullable(TMDB 시즌 번호·시즌 안 화 — 지원 목록에서 빠진 작품의 복구 요약이면 null, lobby §3.4) |
| `animeTitleSchema` | `{ko, en}` 둘 다 nullable(core 읽음 이력 `title` 스키마와 같은 모양) |
| `roomSummarySchema` | `roomId`·`title`·`status`(string)·`visibility`(string — `'PRIVATE'`일 때만 잠금 표시)·`anime{cowatchTitleId, animeId nullable(이은 우리 가이드 작품 ID), title(animeTitleSchema), coverAssetUrl nullable, bannerAssetUrl nullable}`·`episodeRange{start, end}`·`nowEpisode` nullable·`host{userId, nickname nullable, nicknameCode nullable}`·`viewerCount`(0 이상 정수)·`createdAt`·`endedAt` nullable |
| `lobbyPageSchema` | `items`·`facets{animes[{cowatchTitleId, animeId nullable(이은 우리 가이드 작품 ID — 계약 4-2, 작품 목록의 가이드 태그를 가른다), title(animeTitleSchema), roomCount}]}`·`nextCursor` nullable·`total`. `roomCount`는 받지만 화면에 쓰지 않는다 |
| `cowatchTitleSummarySchema`(작품 목록 항목, FDH-261과 같이 씀) | `cowatchTitleId`·`animeId` nullable·`title`(animeTitleSchema)·`coverAssetUrl`(nullable·optional, 목록용 16:9 절대 URL, 계약 6-1·FDH-230 SD-43). `coverAssetUrl`이 빠지거나 null이면 작품명 자리표시를 그린다 |

필수 필드가 빠지면 parse가 throw해 오류 상태가 된다. `nicknameCode`는 `#` 없는 숫자 6자리(0 채움) 문자열이고, 코드를 보이는 화면이 `#`을 붙인다(core-profiles 확정). 로비 카드·메인 블록은 닉네임만 보인다.

### 3.5 로비 화면 (화면 정본: Figma 「💻 FDH-252」 로비 프레임)

| 요소 | 규칙 |
|---|---|
| 상단 | 위에서부터 제목·설명 줄 → 탭 줄 → 조건 줄 → 방 수 줄 → 목록. 제목 오른쪽에 지원 서비스 칩(SD-20, 아래 모양 값)을 `h1` 밖의 형제 요소로 둔다. 탭 줄은 밑줄 탭 전체·공개·비번방(Astryx `TabList`, 목록이 탭 패널)과 오른쪽 끝 「방 만들기」이고, 그 아래 구분선이 「방 만들기」 밑까지 전체 폭으로 이어진다. 조건 줄은 한 줄에 검색 → 작품 선택 드롭다운 → 빈 공간 → 오른쪽 끝 정렬 드롭다운이다(Figma 1a). md 미만 배치는 아래 모바일 행, 모양 값은 §3.6 「모양 값」 표 |
| 검색 | Astryx `TextInput`, 라벨 숨김, 시작 아이콘 돋보기, 폭은 md 이상 360px·md 미만 조건 줄 전체 폭. 입력칸 테두리 안 오른쪽에 지우기 아이콘 버튼과 진행 표시 `Spinner`를 겹쳐 둔다 — 글자를 쳐도 입력칸 폭이 변하지 않는다. 입력 역할은 textbox(Astryx `type`은 text뿐). 지우기는 Astryx `hasClear`가 아니라 `cowatch.lobby.search.clear` 이름의 아이콘 버튼이다 — Astryx 내장 지우기 문구는 ko 카탈로그가 없어 영어로 남는다(`__root.tsx` 주석). 누르면 버퍼를 비우고 입력칸으로 포커스를 돌린다. 50자 초과는 `status={{ type: 'error', message: t('cowatch.lobby.search.tooLong') }}`로 알린다(Astryx가 `aria-invalid`·`aria-describedby`를 붙인다). 진행 표시는 `Spinner` `aria-hidden` + sr-only `role="status"` 「검색 중」(`cowatch.lobby.search.updating`) |
| 작품 선택 | 아래 드롭다운 행의 컴포넌트에 목록 안 검색칸을 더한 것(Figma 1b). 트리거 글씨는 지금 값(「작품 전체」·고른 작품명·「선택한 작품」)이다. 열면 위에서부터 검색칸(「작품 이름 찾기」 — 포커스가 여기로 간다) → 「작품 전체」 → `facets.animes` 순서의 후보 → 맨 아래 안내 「같이보기는 운영자가 고른 작품만 열 수 있어요.」. 후보 한 줄 = 작품명(아래 선택 함수) + 가이드 태그(`animeId`가 null이 아니면 「가이드 있음」, null이면 「가이드 없음」)이고, 고른 항목에 체크 표시를 둔다. 검색칸은 요청을 보내지 않는다 — 앞뒤 공백을 걷고 NFC로 바꾼 입력이 후보 라벨에 대소문자 무시 부분 일치하는 후보만 남기고(「작품 전체」는 늘 남김), 남는 후보가 없으면 「찾는 작품이 없어요」를 보인다. 목록을 닫으면 검색칸을 비운다. Astryx `Selector`의 `hasSearch`는 쓰지 않는다 — 결과 없음 문구가 영어로 박혀 있고(ko 카탈로그 없음) 목록 아래 안내를 둘 자리가 없다. 받는 동안에는 직전에 받은 후보를 그대로 보인다(표시용 ref, 원천은 쿼리). 주소의 `cowatchTitleId`가 후보에 없으면 필터는 유지하고 라벨만 「선택한 작품」 |
| 정렬 | 아래 드롭다운 행의 컴포넌트 하나(칩이 아니다). 트리거 글씨 = 지금 정렬 이름(기본 「시청자 많은 순」), 항목은 시청자 많은 순·시청자 적은 순·최신순 세 개. 값과 주소 규칙은 §3.2 그대로 |
| 드롭다운 | 작품 선택·정렬이 같이 쓰는 로비 드롭다운 컴포넌트 한 곳(Figma CW/Dropdown). 트리거는 버튼(`aria-haspopup="listbox"`·`aria-expanded`)이고 보이는 글씨 앞에 숨긴 라벨(「작품」·「정렬」)을 둔다. 열면 Astryx `Popover` 안에 `role="listbox"` 목록을 그린다 — 항목은 `role="option"`, 고른 항목은 `aria-selected`. 위·아래 화살표로 항목을 옮기고(`aria-activedescendant` — 검색칸이 있으면 포커스는 검색칸에 둔 채), Enter나 클릭으로 고르면 닫고 트리거로 포커스를 돌린 뒤 주소를 바꾼다(탭과 같은 이동 규칙). Esc와 바깥 누름은 값을 바꾸지 않고 닫는다 |
| 목록 | `<ul>` 1열(<md)·2열(md)·4열(lg 이상). 목록 영역은 `tabIndex={-1}`로 포커스를 받을 수 있다. 목록 위 방 수 줄은 `aria-live="polite"`이고, 스켈레톤 동안 「방을 불러오는 중」, 검색어가 있으면 「검색 결과 n개」, 그 밖에는 「지금 열려 있는 방 n개」(n = 마지막 페이지 `total`)다. md 이상에서는 방 수 앞에 LIVE 태그를 둔다(Figma 1a·1d·1g, 6a에는 없다). 다음 커서가 있고 다음 페이지 실패가 아닌 동안 목록 아래 가운데에 「스크롤하면 다음 방을 불러와요」를 둔다 |
| 카드 | 커버(아래 커버 행) 위 왼쪽 위에 「LIVE」와 비번방 잠금 표시(자물쇠 아이콘 + 「비번방」), 오른쪽 위에 시청자 수 알약(users 아이콘 + 「n명」, 0 포함 — 아이콘과 보이는 글씨는 `aria-hidden`이고 숨긴 글씨 「시청자 n명」이 읽힌다). 본문은 위에서부터 방제(한 줄 말줄임) → 회차 줄(현재 회차 칩 · 회차 범위 · 「가이드 없음」 태그 — `anime.animeId` null, 이은 우리 가이드 작품이 없는 작품) → 작품명 줄(고른 작품명, 한 줄 말줄임 — 아래 작품명 행) → 방장 줄(「방장 {닉네임} · {시작 시각} 시작」, 시작 시각은 `Intl.RelativeTimeFormat`·표시 언어, 1분 미만은 「방금 시작」) → 「참여하기」(본문 폭 전체, 접근 이름 「{방제} 참여하기」 — `aria-label={t('cowatch.room.joinLabel', { title })}`). 작품명은 본문 줄과 커버 자리표시에 쓰고, 커버 그림의 `alt`는 비운다 — 바로 아래 본문 줄에 작품명이 있다(Figma 1a·방 카드 컴포넌트 3364:2016) |
| 회차 표기 | 시즌·화는 회차 참조의 TMDB 시즌 번호·시즌 안 화다. 시즌을 걸치는 방(`start.season ≠ end.season`)만 현재 회차에 시즌을 붙인다. 범위는 한 시즌이면 「시즌 1 · 1~4화」, 걸치면 「시즌 1 5화 → 시즌 2 4화」. 번호가 null인 회차가 있으면 현재 회차 칩을 숨기고 범위는 「회차 정보 없음」. 회차 제목 외 정보(줄거리·썸네일)는 없다(NFR-5) |
| 작품명 | `lib/anime-title.ts` 한 모듈 — 순수 함수 `pickAnimeTitle(title, language)`(표시 언어 값 → 다른 언어 값 → null, 빈 문자열은 없는 값), 단건용 훅 `useAnimeTitle(title)`(`useLanguage()`로 언어 변경을 구독하고 null이면 `cowatch.room.animeUnknown`), 목록용 훅 `useAnimeTitlePicker()`(같은 구독으로 `(title) => string` 함수를 돌려준다 — 훅은 반복문 안에서 부를 수 없으므로 목록·옵션 라벨은 이 함수를 map 안에서 쓴다). 카드처럼 제목 하나를 그리는 곳은 `useAnimeTitle`, 작품 후보(드롭다운 항목 라벨)·FDH-261 자동완성 항목처럼 목록을 만드는 곳은 `useAnimeTitlePicker`를 쓰고, 화면마다 `pickAnimeTitle`과 `useLanguage`를 조합해 언어를 고르는 코드를 두지 않는다 |
| 커버 | 커버 슬롯 컴포넌트 하나를 로비 카드·메인 큰 카드·캐러셀 카드·순위 행 썸네일이 같이 쓴다. `CurationCard` 선례대로 슬롯 상자가 Figma 커버 자리 비율로 크기를 쥐고(`overflow-hidden`) 그 안에 `<img src={주소} alt={고른 작품명} className="size-full object-cover">` — 주소는 자리에 따라 부르는 쪽이 넘긴다(로비 카드·순위 썸네일 `coverAssetUrl`, 메인 큰 카드·캐러셀 카드 `bannerAssetUrl`). URL은 서버가 준 절대값 그대로 쓰고 FE가 주소를 붙이지 않는다. 로비 카드·캐러셀 카드·순위 행 썸네일은 `loading="lazy"`, 메인 큰 카드는 즉시 로딩. 받은 주소가 null이거나 `error`가 나면 같은 상자에 작품명 자리표시(고른 작품명, 없으면 「작품 정보 없음」)를 그린다. 순위 행 썸네일은 자리표시 글씨 없이 바탕만 그리고 `alt=""`다 — 바로 옆 줄에 작품명이 있다. 로비 카드도 같은 까닭으로 `alt=""`이고 자리표시 글씨는 그린다 |
| null 표시 | 작품명 두 언어 null → 「작품 정보 없음」. `coverAssetUrl`·`bannerAssetUrl` null → 그 자리의 커버 자리표시. `host.nickname` null → 방장 줄에서 「방장 {닉네임} · 」를 빼고(코드도 보이지 않는다) 「{시작 시각} 시작」만 — FDH-261 방 모달과 같은 규칙 |
| 버튼 | 로비 카드 「참여하기」·탭 줄 「방 만들기」·「첫 방 만들기」·작품 칸 작품(`{kind: 'create', anime: {cowatchTitleId, title}}`, 열기 전에 FDH-261 §3.7 `seedCreateDraft`로 보관본에 심는다, SD-21)와 메인 블록의 「참여하기」·md 미만 캐러셀 카드(§3.6)는 모두 로비 동작 모듈의 공용 핸들러 한 곳을 부르고, FDH-261이 그 핸들러를 채운다. 핸들러는 부른 자리(`'lobby'`·`'main'`)를 인자로 받는다 — 방 모달로 옮길 때 로비 조건과 로비에서 열었다는 표시를 실을지가 자리마다 다르다(FDH-261 §3.5). 그전에는 무동작 `// STUB(FDH-261): 참여·방 만들기 동작 · 회수조건: web-join 머지`. 채워질 동작(FDH-261 정의): 공개방 카드는 확인 모달 없이 입장 요청을 보내고, 결과(인계 완료 3e·활성화 만료·거절 — 403 `kicked`·404·5xx·`network-error` 등)는 방 주소로 이동해 방 모달에서 보인다. 페이지를 옮기는 결과(W10·W10b·W12)와 로그인 창은 예외다. 비번방 카드는 `/cowatch/rooms/{id}`로 이동해 로비 위 방 모달(3a)을 연다(사용자 확정 DJ-2). 로비에서 부른 방 모달 이동은 `search: (prev) => prev`로 로비 조건을 이어 가고 `resetScroll: false`를 준다. 메인 블록에서 부른 이동은 로비 조건이 없어 search 없이 간다(메인의 search를 옮겨 싣지 않는다). 마운트 때 확장 확인(계약 4-3)은 로비와 메인 블록이 같이 부르는 훅 한 곳에 두고 그 안에 별도 주석 `// STUB(FDH-261): 로비·메인 블록 마운트 확장 확인 · 회수조건: web-join 머지` |
| 상태 | 첫 페이지 대기 = 카드 스켈레톤 8개(Figma 1g) · 다음 페이지가 300ms 넘게 걸림 = 하단 스켈레톤 1행 · 끝 = 끝 줄 · 다음 페이지 실패 = 문구 + 「다시 시도」 줄(같은 커서로 `fetchNextPage`) · 첫 페이지 실패 = 공용 `InlineFailure` · 0개이고 다음 커서 없음 = 아래 두 빈 상태(Astryx `EmptyState`) · 0개인데 다음 커서 있음 = 스켈레톤을 유지하고 그 아래 감시 요소를 둔다(화면 안이라 곧바로 다음 페이지를 부른다). 두 스켈레톤은 `role="status"` + `aria-label={t('cowatch.lobby.loading')}` |
| 포커스 | 누르면 사라지는 버튼 뒤 포커스를 body로 떨어뜨리지 않는다. 첫 페이지 「다시 시도」·「조건 초기화」 → 목록 영역, 다음 페이지 「다시 시도」 → 목록 영역, 「검색 지우기」 → 검색 입력칸. 작품 칸: 다음 페이지를 받아 늘린 뒤 버튼이 남으면 「더 보기」, 마지막 늘리기로 버튼이 사라지면 새로 보인 첫 작품, 다음 페이지 실패·그 「다시 시도」 → 작품 칸 영역(`tabIndex={-1}`) |
| 빈 상태 | 조건 = `visibility`·`cowatchTitleId`·`title` 중 하나라도 있음. 세 화면 모두 Astryx `EmptyState`. 조건 없음 → 아래 「빈 로비 작품 칸」 행(안내 띠 + 작품 칸). 작품 목록 첫 페이지가 실패했거나 작품이 0개면 흰 카드 상자 안에 모니터 아이콘·「아직 열린 방이 없어요」·설명 「첫 방을 만들고 링크를 친구에게 보내 보세요. 같은 회차를 보는 사람이 모이면 채팅이 시작돼요.」·「첫 방 만들기」(Figma 1f). 검색어 있음 → 상자 없이 찡그린 얼굴 아이콘·「‘{검색어}’로 열린 방이 없어요」·설명 「같이보기는 운영자가 고른 작품만 열 수 있어요. 목록에 있는 작품이라면 직접 방을 만들어 보세요.」·「검색 지우기」 하나(Figma 1d — 탭·작품이 함께 걸려 있어도 이 화면). 검색어 없이 탭·작품만 → 같은 모양에 「조건에 맞는 방이 없어요」·「조건 초기화」 하나(설명 없음). 검색어 뒤 조사 「로/으로」는 es-hangul `josa.pick(검색어, '으로/로')`가 검색어 끝 글자로 고른다 — 받침 없는 한글 음절이거나 ㄹ 받침이면 「로」, 다른 받침이면 「으로」, 한글 음절이 아니면 「로」. ko 문구는 이 값을 `{{ro}}`로 받고 en 문구는 쓰지 않는다 |
| 빈 로비 작품 칸 | `routes/-CowatchLobbyNone.tsx`(조건 없음·0개 갈래)와 `routes/-CowatchTitleShelf.tsx`(작품 칸·스켈레톤). 띠 = 흰 상자 한 줄(모니터 아이콘 · 제목 「아직 열린 방이 없어요」(`h2`)와 설명 · 「첫 방 만들기」), 좁으면 줄을 바꾼다. 작품 칸 = 영역(`section`, 접근 이름 = 칸 제목, `tabIndex={-1}`) 안에 머리(제목 「이 작품들로 방을 열 수 있어요」(`h2`)·설명) → `<ul>` 2열(<md)·3열(md)·6열(lg 이상) → 「{n}개 더 보기」(Astryx `Button` secondary, `aria-controls` = 목록, 받는 동안 `isLoading`) · 끝 줄 · 다음 페이지 실패(공용 `InlineFailure`, 다시 시도 = `cowatch.lobby.retry`) 중 하나. 작품 = `<button>` 하나, 접근 이름 「{작품명}{로/으로} 방 만들기」(`cowatch.lobby.shelf.createWith`, 조사는 빈 상태 행과 같은 es-hangul `josa.pick`), 안에 커버 슬롯(16:9, `coverAssetUrl ?? null`, 자리표시는 작품명, 위 커버 행) · 덮개와 알약 「이 작품으로 방 만들기」(`aria-hidden`, `group-hover`·`group-focus-visible`에서만 보임) · 작품명 한 줄 말줄임 · `animeId`가 null이 아니면 「가이드 있음」 태그. 보이는 수는 컴포넌트 state(처음 12, 「더 보기」마다 12씩). 스켈레톤은 `role="status"` + `aria-label={t('cowatch.lobby.shelf.loading')}`. 화면 정본: Figma 「💡 같이보기 빈 로비 개선 (제안)」 E1·E2·Interaction Spec |
| 방 목록 끝 작품 칸 | 조건이 없고 방이 1개 이상이며 다음 커서가 없을 때만, 방 목록 끝 줄 아래에 구분선을 두고 같은 작품 칸 컴포넌트(`-CowatchTitleShelf.tsx`)를 그린다(SD-22). 작품 목록은 이 조건이 참이 된 뒤에만 요청한다. 기다리는 동안 작품 칸 스켈레톤, 첫 페이지 실패·0개면 아무것도 그리지 않는다. 작품 칸 안의 「더 보기」·끝 줄·작품 누름은 빈 로비 작품 칸과 같다 |
| 모바일 | md 미만(CSS 폭 판별)에서 제목 위에 안내 띠 「같이보기는 PC 크롬에서 쓸 수 있어요. 여기서는 열린 방을 둘러볼 수 있고, 참여는 PC에서 해 주세요.」를 두고 설명 줄은 그리지 않는다. 탭 줄에 「방 만들기」가 없다. 검색은 한 줄 전체 폭이고 그 아래 줄에 작품 선택·정렬 드롭다운을 왼쪽부터 나란히 둔다. 방 수 줄에 LIVE 태그가 없다(Figma 6a). 카드 「참여하기」와 빈 상태 「첫 방 만들기」는 그대로 둔다 — 누르면 FDH-261 핸들러가 PC 크롬 안내로 보낸다 |

무한 스크롤 감시: 목록 끝 요소를 `IntersectionObserver(rootMargin '0px 0px 100% 0px')`로 보고 교차 여부를 컴포넌트 상태로 든다. effect가 교차 && `hasNextPage` && `!isFetching` && `!isFetchNextPageError` && `!isPlaceholderData`를 이 값들이 바뀔 때마다 다시 평가해 `fetchNextPage`를 부른다 — 관찰자 콜백은 교차 상태가 바뀔 때만 불리므로, 짧거나 빈 페이지가 붙은 뒤 감시 요소가 화면 안에 머물러도 요청이 이어진다. `!isFetching`은 받아 둔 페이지 재조회(재진입·창 복귀)를 `fetchNextPage`가 취소하지 않게 한다. 평탄화는 `roomId` 첫 등장만 남기고 순서를 지킨다. 다음 페이지 400은 `queryClient.resetQueries({ queryKey, exact: true })`로 첫 페이지부터 다시 받되, 컴포넌트가 복구한 키를 기억해 같은 키에서는 한 번만 한다. 복구 뒤 다시 400이면 다음 페이지 실패 줄로 떨어뜨린다. 조건이 바뀌면 기억을 비운다.

### 3.6 메인 블록 (`routes/-CowatchSpotlight.tsx`, 화면 정본: Figma 「💻 FDH-252」 섹션 7)

- `routes/index.tsx` loader 맨 앞(로그인 확인 분기보다 먼저)에서 스위치가 켜져 있으면 `queryClient.prefetchQuery(cowatchSpotlightQueryOptions())`를 기다리지 않고 발사한다. 이 파일 머리 주석의 loader 합성 규칙(부트스트랩 하나만, auth 확정 뒤 발사)에 「같이보기 블록은 로그인과 무관한 응답이라 auth 확정 전에 기다리지 않고 발사한다」를 같은 PR에서 더한다.
- `MainSections`의 `CowatchBanner` 자리에 둔다. `useQuery`(Suspense 아님, 오류를 던지지 않음) — 메인 본문의 Suspense·오류 경계에 걸리지 않게 블록이 자기 상태를 직접 가른다. 상태별 모양은 FDH-26 메인 규약을 따른다: 컴포넌트별 스피너를 두지 않고, CLS 0.1 이하가 하드 목표이며, 실패는 섹션 단위로 격리하고, 빈 섹션은 안내 없이 숨긴다(ARCH-FDH-26 §2·§3, SPEC-FDH-26-curation §3 — 큐레이션 섹션은 카드가 오기 전 머리를 먼저 세우고, 실패하면 머리 아래 `InlineFailure`로 그 섹션만 다시 받는다).
  - 대기(`data` 없음, 또는 오류 뒤 「다시 시도」로 다시 받는 중): 머리 + 블록 본문 높이 그대로의 스켈레톤 상자 + 구분선. 블록은 메인 맨 위라 도착 때 끼어들면 아래 이어보기·큐레이션이 통째로 밀린다. 본문 높이는 폭별로 고정(lg 이상 372 · md 이상 lg 미만 280 · md 미만 200, 모양 값 표)이라 그 값으로 자리를 잡는다. 스켈레톤은 `role="status"` + `aria-label={t('cowatch.lobby.loading')}`(「방을 불러오는 중」 — 로비 문구를 같이 쓴다).
  - 오류(`retry` 규칙대로 다시 보낸 뒤): 머리 아래 본문 자리에 공용 `InlineFailure`(`cowatch.lobby.error` 「방 목록을 불러오지 못했어요」 · `cowatch.lobby.retry` 「다시 시도」 = `refetch`) + 구분선. 실패는 `lib/observability.ts`에 더한 함수로 상태 코드만 콘솔에 남긴다.
  - 0개: 블록과 구분선을 그리지 않는다(`null`).
  - 1개 이상: 아래 배치.
- 머리: 작은 윗줄 「같이보기」 아래 제목 「지금 가장 많이 보는 방」, 오른쪽 끝(아래 맞춤)에 `/cowatch` 링크 「방 전체 보기 →」(md 미만은 「전체 보기 →」 — 두 문구를 CSS로 가른다).
- 두 배치를 모두 그리고 폭은 CSS(`hidden lg:flex` 류)로 가른다. lg 이상: 1위 큰 카드(남는 폭 전부) + 오른쪽 1~5위 목록(폭 고정). 목록 항목은 버튼이고 누르면 큰 카드가 그 방으로 바뀐다(`aria-pressed`). 공개방이 1개면 목록 없이 큰 카드만 전체 폭으로 그린다.
- lg 미만: 한 장이 블록 전체 폭을 쓰는 순환 없는 캐러셀(순번 표시 없음). Astryx `Carousel`은 `hasButtons={false}`·`hasEdgeFade={false}`·`gap={0}`·`hasSnap`으로 두고, 이전·다음 버튼(「이전 방」·「다음 방」)은 블록이 직접 그린다 — 내장 버튼은 원형이고 시작 위치에서 이전 버튼을 숨기지만, 시안은 양옆 띠 안의 흰 꺾쇠이고 끝에서도 보이는 채로 비활성이다. 버튼 활성은 지금 슬라이드 순번 상태로 가른다(처음이면 「이전 방」, 끝이면 「다음 방」이 `disabled`). 버튼은 스크롤 컨테이너를 한 장 폭만큼 옮기고 순번을 바꾸며, 스와이프로 스크롤이 멈추면 스크롤 위치로 순번을 다시 맞춘다. `Carousel`이 스크롤 컨테이너를 밖으로 내주지 않으면 같은 뜻(`aria-roledescription="carousel"` 영역·슬라이드 group)의 가로 스크롤 스냅 컨테이너를 직접 둔다. 공개방이 1개면 버튼을 그리지 않는다.
- 블록 아래 가로 구분선으로 가이드 섹션과 나눈다(배경 띠·별도 머리 없음).
- 두 배치는 각각 접근 이름이 있는 영역이다(「순위 목록」 `cowatch.spotlight.ranking` / 「방 캐러셀」 `cowatch.spotlight.carousel`).
- 큰 카드 선택은 순번이 아니라 `roomId`로 든다. 재조회 뒤 지금 목록에 그 방이 없으면 1위로 돌아간다.
- 큰 카드와 md 이상 캐러셀 카드: 카드 본문은 방 주소 링크(접근 이름 = 방제)이고, 「참여하기」는 그 링크 밖의 형제 버튼이다(접근 이름 「{방제} 참여하기」 — 로비 카드와 같은 `cowatch.room.joinLabel`). 버튼은 카드 오른쪽 아래에 절대 위치로 겹쳐 보이되 DOM에서는 링크 안에 넣지 않는다 — 링크 안의 버튼은 대화형 요소가 겹친다. 카드 본문을 누르면 입장 요청 없이 방 주소로 가서 방 모달이 열리고, 「참여하기」는 로비 카드 「참여하기」와 같은 공용 핸들러(§3.5 버튼 행, 부른 자리 `'main'`)를 불러 곧바로 참여한다(Figma 인터랙션 노트 3453:6443 — 로비 공개방과 같은 즉시 참여, 비로그인은 로그인 창 1h). 메인에는 공개방만 오므로 비번방 분기(방 모달 3a)는 여기서 일어나지 않는다.
- md 미만 캐러셀 카드: 링크 없이 카드 전체가 즉시 참여 버튼 하나다(접근 이름 「{방제} 참여하기」, 보이는 「참여하기」 글씨 없음). 누르면 위와 같은 공용 핸들러를 부른다 — PC 크롬 계열이 아니면 FDH-261 흐름대로 PC 크롬 안내(W10b)로 가고, 비회원이면 로그인 창이 먼저다.
- 캐러셀 슬라이드마다 두 모양(md 이상 = 링크 + 버튼, md 미만 = 카드 전체 버튼)을 그리고 CSS로 하나만 보인다. 숨은 쪽은 `display: none`이라 탭 멈춤·접근성 트리에 남지 않는다.
- 참여가 진행 중인 동안 누른 버튼은 FDH-261 참여 동작의 진행 중 플래그로 비활성이다.
- 두 배치가 같이 쓰는 링크 대상 함수 한 곳에 FDH-261 전에는 `/cowatch`를 두고 `// STUB(FDH-261): 방 주소 라우트 없음 · 회수조건: /cowatch/rooms/$roomId 도착`. 「참여하기」가 부르는 공용 핸들러와 마운트 확장 확인은 §3.5 버튼 행의 STUB(§7 ①·②)를 같이 쓴다.
- 확장 확인: 블록이 방 카드를 그릴 때 로비와 같은 확장 확인 훅(§3.5 버튼 행)을 한 번 부르고 결과를 블록이 떠 있는 동안 들고 있는다. 메인 본문은 세션 확정 뒤에만 그려지므로 확인도 세션 확정 뒤다. 스켈레톤·오류·0개(블록 없음)일 때는 부르지 않는다 — 카드가 없으면 참여할 곳이 없다.

| 자리 | 보이는 것 |
|---|---|
| 큰 카드·캐러셀 카드 | 배너 포스터(`bannerAssetUrl`)가 카드 전체를 덮고(로비 카드와 같은 커버 슬롯, 큰 카드는 즉시 로딩) 그 위에 글씨를 얹는다. 위: 「LIVE」 · 시청자 수 알약(LIVE 바로 오른쪽, 이름 규칙은 §3.5 카드 행). 아래: 현재 회차 칩 + 작품명 → 방제 → 방장 줄, 그 오른쪽 아래 「참여하기」(위 링크·버튼 규칙 — md 미만 캐러셀 카드는 「참여하기」 없이 카드 전체가 버튼). 잠금 표시(메인은 공개방만)·회차 범위·「가이드 없음」은 없다. 회차 칩·방장 줄·null 표시는 §3.5 규칙 그대로 |
| 1~5위 목록 항목 | 순번 · 작품 썸네일(커버 슬롯에 `coverAssetUrl`, §3.5 커버 행) · 두 줄 글씨(위 = 방제, 아래 = 「작품명 · n명 참여 중」) |

CodeGen이 Figma 섹션 7과 대조하고, 다르면 Figma 값으로 이 표를 먼저 고친다.

**모양 값** — 로비(Figma 1a·1b·1d·1f·1g·6a)와 메인 블록(섹션 7)의 모양. 토큰이 있으면 토큰 이름, 없으면 px 값이다. Figma와 다르면 Figma 값으로 이 표를 먼저 고친다.

| 대상 | 값 |
|---|---|
| 로비 바탕 | 로비 본문 바탕은 메인·가이드 목록과 같은 흰 면(`--color-background-surface`, 셸 기본값)이다 — 로비 루트에 `data-page`를 두지 않는다. 카드·검색 입력·드롭다운·방 수 줄 LIVE 칩·스켈레톤은 같은 흰 면 위에서 `--color-border` 테두리로 구분한다. 셸의 `has-[[data-page=cowatch]]:bg-body`는 설치 안내·끝난 방·PC 크롬 아님 화면(`HandoffLayout`)이 쓴다 |
| 로비 여백 | 로비 섹션은 셸 `<main>`의 최대 폭·좌우 여백(`max-w-360`·`px-4 lg:px-12` — 1440에서 좌우 48)을 그대로 쓰고, 자기 최대 폭·좌우 여백을 다시 두지 않는다. 세로 간격은 제목·설명 줄 → 24 → 탭 줄 → 24 → 조건 줄 → 24 → 방 수 줄 → 24 → 목록, 제목과 설명 사이 6 |
| 제목·설명 줄 | 제목 `Heading/H1`(24px Bold) `--color-text-primary`, 설명 `Body/Default`(14px Medium) `--color-text-secondary` |
| 탭 줄 | 탭 높이 40, 탭 글자 16px — 선택 탭 Bold `--color-text-primary`, 나머지 Medium `--color-text-secondary`. 탭 사이 28, 선택 탭 밑줄 2px. 탭 줄 아래 1px `--color-border` 구분선이 전체 폭 |
| 「방 만들기」 | 높이 34, radius 10, 좌우 여백 14, 14px Bold, 배경 `--color-accent`·글씨 `--color-text-on-accent`. 탭 줄이 아래 정렬이라 버튼 아래를 6 띄워 구분선에 붙지 않게 한다 |
| 검색 입력 | 높이 44, radius `--radius-inner`(8), 배경 surface·테두리 `--color-border`, 돋보기 20px, 좌우 여백 16, 글씨 17px Medium(안내 글씨 `--color-text-secondary`) |
| 드롭다운 트리거 | 높이 44, radius 12, 배경 surface·테두리 `--color-border`, 여백 왼쪽 14·오른쪽 12, 14px Medium, 오른쪽 16px 아래 꺾쇠, 폭은 글자 폭. 조건 줄 요소 사이 12 |
| 드롭다운 목록 | 작품 목록 폭 320(정렬 목록은 트리거 폭 이상), 배경 surface·테두리 `--color-border`·radius 12·여백 8·그림자 0 4px 16px rgba(0,0,0,0.12), 항목 사이 2. 검색칸은 높이 40·radius 8·배경 `--color-background-body`·16px 돋보기·14px Medium `--color-text-secondary`. 항목은 여백 위아래 10·좌우 12, radius 8, 14px Medium이고, 고른 항목은 배경 `--color-background-body`·Bold·오른쪽 16px 체크. 목록 아래 안내는 12px Medium `--color-text-secondary`, 여백 위아래 8·좌우 12 정렬 목록은 트리거 왼쪽 끝에 맞춰 열고, md 이상(트리거가 조건 줄 오른쪽 끝)에서만 오른쪽 끝에 맞춘다 |
| 가이드 태그 | 알약(radius 끝까지 둥글게), 여백 위아래 2·좌우 8, 12px Medium. 「가이드 있음」 = 배경 surface·테두리 `--color-border`·글씨 `--color-text-primary`, 「가이드 없음」 = 배경 `--color-background-body`·글씨 `--color-text-secondary`. 로비 카드 회차 줄의 「가이드 없음」도 이 모양 |
| 방 수 줄 | LIVE 태그 = 알약, 배경 surface·테두리 `--color-border`, 여백 위아래 2·좌우 8, 6px `--color-brand-coral` 점 + 12px Bold 「LIVE」(사이 4). 태그와 방 수 사이 8, 방 수 14px Medium `--color-text-secondary` |
| 목록 | 카드 사이 가로·세로 20 |
| 방 카드 | radius `--radius-container`(16), 테두리 `--color-border`, 배경 surface. 커버 높이 176(폭 321 기준 — `aspect-video`로 둬도 된다, 차이 약 4.6px), 커버 안 여백 12, 커버 위 배지 사이 6. 본문 여백 위 14·좌우·아래 16, 줄 사이 10. 방제 15px Bold `--color-text-primary`, 회차 범위·방장 줄 12px Regular `--color-text-secondary`, 작품명 줄 12px Medium `--color-text-primary`, 회차 줄 요소 사이 8 |
| 「LIVE」 배지(커버 위) | 배경 `--color-brand-coral`, 글씨 `--color-text-on-accent` 11px Bold, 6px 흰 점(글자와 사이 5), radius 6, 여백 위아래 3·좌우 8 |
| 잠금·시청자 수 알약 | 배경 rgba(23,23,23,0.72), 흰 글씨 11px Bold, radius 6, 여백 위아래 3·좌우 8, 아이콘(잠금 lock 10px·시청자 users 11px)과 글자 사이 5 |
| 현재 회차 칩 | 배경 `--color-accent`, 글씨 `--color-text-on-accent` 12px Bold, radius 6, 여백 위아래 3·좌우 8 |
| 카드 「참여하기」 | 배경 `--color-accent`, 글씨 `--color-text-on-accent` 13px Bold, 높이 36, radius 10, 본문 폭 전체 |
| 커버 자리표시 | 바탕 `--color-accent`, 작품명 13px Bold `--color-text-on-accent`(로비 카드는 슬롯 왼쪽 아래). 순위 행 썸네일은 바탕만. 메인 블록(큰 카드·캐러셀)처럼 흰 글씨를 커버 위에 얹는 카드는 모드와 무관하게 `--color-cover-under-text`(#262626 — `--color-accent`의 라이트 값)와 흰 글씨를 쓴다 — 다크 모드에서 `--color-accent`가 밝아져 흰 글씨가 묻히지 않게 |
| 줄바꿈 | 같이보기 화면(로비·메인 블록·만들기·방 모달·넘김 안내)의 한국어는 띄어쓰기에서만 줄을 바꾸고(`word-break: keep-all`), 한 줄에 들어가지 않는 붙여 쓴 문자열만 아무 데서나 끊는다(`overflow-wrap: anywhere`). 방 제목도 같다. 가로로 나란한 짧은 항목(LIVE 배지 등)은 줄어들지 않게 둬 낱말 가운데서 끊기지 않게 한다 |
| 스켈레톤 | 카드 스켈레톤 = 방 카드와 같은 흰 테두리 상자 안에 커버 자리·막대 3개·버튼 자리 막대. 색 `--color-border`, 막대 radius 6. 다음 페이지 스켈레톤 줄은 불투명도 0.7. 메인 블록 스켈레톤 = 머리는 실제 머리 그대로, 본문 자리는 블록 전체 폭·본문 높이(아래 메인 행들의 폭별 높이)의 상자 하나, 색 `--color-border`, radius 16 |
| 모바일 안내 띠 | 배경 `--color-brand-coral-soft`, 글씨 `--color-brand-coral` 13px Medium, radius 12, 여백 위아래 12·좌우 14 |
| 스크롤 안내 | 12px `--color-text-secondary`, 가운데 정렬 |
| 빈 상태 | 열린 방 없음(Figma 1f)은 흰 상자(방 카드와 같은 바탕·테두리·radius) 안 가운데 — 상자 여백 위아래 72, 요소 사이 10, 모니터 아이콘 40, 제목 18px Bold `--color-text-primary`, 설명 13px Regular `--color-text-secondary`, 「첫 방 만들기」는 높이 44·좌우 여백 20·radius 12·14px Bold, 배경 `--color-accent`·글씨 `--color-text-on-accent`. 검색 결과 없음·조건 결과 없음(Figma 1d — 공용 EmptyState NoResult)은 상자 없이 가운데 — 여백 위아래 32, 요소 사이 12, 찡그린 얼굴 아이콘 32, 제목·설명 모두 `Body/Default`(14px Medium) `--color-text-secondary`, 「검색 지우기」·「조건 초기화」는 보조 버튼(배경 surface·테두리 `--color-border`, 높이 44·좌우 여백 16·radius 12, `Body/Large` 17px Medium `--color-text-primary`) |
| 지원 서비스 칩 | 제목 오른쪽 8, 세로 가운데. 알약(radius 끝까지 둥글게), 배경 surface·테두리 `--color-border`, 여백 위아래 2·좌우 8, 12px Medium `--color-text-secondary`. 점 없음 |
| 빈 로비 안내 띠 | 흰 상자(방 카드와 같은 바탕·테두리·radius), 여백 위아래 24·좌우 28, 요소 사이 가로 20(줄을 바꾸면 세로 16). 모니터 아이콘 36, 제목 18px Bold `--color-text-primary`와 설명 13px Regular `--color-text-secondary` 사이 6, 「첫 방 만들기」는 위 빈 상태 행과 같다. 띠와 작품 칸 사이 40 |
| 작품 칸 | 머리·목록·버튼 줄 사이 20. 제목 20px Bold `--color-text-primary`, 설명 14px Regular `--color-text-secondary`, 둘 사이 4. 작품 사이 가로 16·세로 24. 작품은 커버(16:9, radius 10)와 글자 묶음 사이 10, 작품명 15px Medium `--color-text-primary`와 「가이드 있음」(위 가이드 태그 행) 사이 6. 덮개 `--color-cover-veil` 불투명도 0.45, 알약 배경 `--color-on-cover-under-text`·글씨 `--color-cover-under-text`(모드와 무관한 고정색) 14px Bold, 여백 위아래 8·좌우 16. 「더 보기」는 Astryx secondary 버튼 가운데 정렬. 끝 줄은 12px `--color-text-secondary` 가운데 정렬(스크롤 안내와 같다) |
| 메인 블록 머리 | 윗줄 「같이보기」 12px Medium `--color-text-secondary`, 자간 0.18. 제목 29px Medium, 줄 높이 1.241. 머리 줄은 아래 맞춤, 머리와 본문 사이 16 |
| 메인 큰 카드(lg 이상) | 블록 높이 372 고정. 큰 카드는 남는 폭 전부, radius 16, 여백 28. 커버가 카드 전체를 덮고 아래로 짙어지는 스크림(검정 불투명도 위 0.05 → 45% 지점 0.35 → 아래 0.82) 위에 글씨. 위 줄은 「LIVE」 · 간격 10 · 시청자 수 알약. 아래 묶음은 현재 회차 칩 + 작품명 14px Medium 흰색 → 방제 28px Bold 흰색 한 줄 말줄임 → 방장 줄 14px Regular 흰색. 「참여하기」는 오른쪽 아래 흰 버튼 모양(배경 흰색·글씨 `--color-text-primary`, 높이 40·radius 10·14px Bold·좌우 여백 22) |
| 순위 목록(lg 이상) | 폭 400 고정, 큰 카드와 사이 16. 행 높이 = 372의 5분의 1(공개방이 5개보다 적어도 같은 높이로 위부터), 행 사이 간격 없음. 행은 radius 12, 여백 위 10·오른쪽 12·아래 10·왼쪽 14. 순번 14px Bold(폭 16, 가운데), 썸네일 64×40 radius 6, 방제 14px(선택 행 Bold, 나머지 Medium), 아래 줄 12px `--color-text-secondary`. 선택 행은 배경 `--color-background-body`·테두리 `--color-border-emphasized`, 순번과 아래 줄 글씨 `--color-brand-coral`. 선택되지 않은 행은 테두리·배경 없음 |
| 캐러셀 슬라이드(lg 미만) | 한 장이 블록 전체 폭. md 이상은 높이 280, 여백 위아래 22·좌우 44, 방제 22px 한 줄, 「참여하기」 있음. md 미만은 높이 200, 여백 위아래 16·좌우 38, 방제 18px 두 줄까지, 「참여하기」 없음. 아래 스크림 없이 양옆 어두운 띠(md 이상 폭 72·md 미만 56, 바깥 검정 0.72 → 안쪽 0) |
| 캐러셀 화살표 | 원 배경 없는 흰 꺾쇠(9×20, 선 2px), 띠 안 세로 가운데·가로는 띠 바깥 끝에서 md 이상 20·md 미만 14 안쪽. 누름 영역은 띠 폭 전체(44 이상). 비활성은 보이는 채로 불투명도 0.35 |
| 블록 구분선 | 블록 아래 1px `--color-border` |

### 3.7 문구 (ko 정본 · en 초안)

키는 `cowatch.lobby.*`·`cowatch.room.*`·`cowatch.spotlight.*`와 진입 로그인 창의 `auth.login.cowatchLobby.*`(FDH-28 SD-2). Figma에 같은 자리의 문구가 있으면 CodeGen이 대조하고, 다르면 Figma 값으로 이 표를 먼저 고친다. 방제는 번역하지 않고, 작품명은 서버가 준 두 언어 중 선택 함수(§3.5)가 고른다. 수를 받는 문구는 `count`를 넘기면 i18next가 `_one`·`_other`를 먼저 찾으므로, 영어 단수가 틀어지는 키만 복수형 두 벌을 두고 두 언어에 같은 키를 둔다(`locales.test.ts`의 키 집합 동일 검사). `cowatch.lobby.empty.filteredWithQuery`·`cowatch.lobby.shelf.createWith`의 `{{ro}}`는 §3.5 빈 상태 행의 조사 함수 값이고 en 문구는 이 변수를 쓰지 않는다(`locales.test.ts`의 한국어 전용 보간 허용 목록에 둘 다 둔다). `cowatch.lobby.shelf.more`의 `count`는 다음에 늘어날 작품 수이고 en 문구가 단수·복수로 갈리지 않아 복수형 키를 두지 않는다. 방장 줄은 닉네임이 있으면 `hostLine`(안의 `started`는 `started` 또는 `startedJustNow`로 만든 문구), 없으면 `started`·`startedJustNow` 문구만 쓴다.

| 키 | ko | en |
|---|---|---|
| `cowatch.lobby.title` / `.description` | 같이보기 / 같은 회차를 보는 사람들과 채팅하며 함께 봐요. PC 크롬에서 쓸 수 있어요. | Watch together / Chat with people watching the same episode. Available in desktop Chrome. |
| `cowatch.lobby.netflixOnly` (제목 옆 지원 서비스 칩, SD-20) | 현재는 넷플릭스만 지원해요 | Netflix only for now |
| `cowatch.lobby.search.label` / `.placeholder` | 방 검색 / 작품명이나 방 제목으로 검색 | Search rooms / Search by anime or room title |
| `cowatch.lobby.search.clear` / `.updating` / `.tooLong` | 검색어 지우기 / 검색 중 / 검색어는 50자까지 입력할 수 있어요 | Clear search / Searching / Search terms can be up to 50 characters |
| `cowatch.lobby.tab.all` / `.public` / `.private` | 전체 / 공개 / 비번방 | All / Public / Private |
| `cowatch.lobby.anime.label` / `.all` / `.selected` | 작품 / 작품 전체 / 선택한 작품 | Anime / All anime / Selected anime |
| `cowatch.lobby.anime.find` / `.findEmpty` / `.notice` | 작품 이름 찾기 / 찾는 작품이 없어요 / 같이보기는 운영자가 고른 작품만 열 수 있어요. | Find anime / No matching anime / Rooms can only be opened for titles our team has picked. |
| `cowatch.lobby.sort.label` / `.viewersDesc` / `.viewersAsc` / `.latest` | 정렬 / 시청자 많은 순 / 시청자 적은 순 / 최신순 | Sort / Most viewers / Fewest viewers / Newest |
| `cowatch.lobby.create` | 방 만들기 | Create room |
| `cowatch.lobby.count_one` / `_other` | 지금 열려 있는 방 {{count}}개 / 지금 열려 있는 방 {{count}}개 | {{count}} open room / {{count}} open rooms |
| `cowatch.lobby.searchCount_one` / `_other` | 검색 결과 {{count}}개 / 검색 결과 {{count}}개 | {{count}} result / {{count}} results |
| `cowatch.lobby.loading` / `.end` / `.scrollHint` | 방을 불러오는 중 / 모든 방을 봤어요 / 스크롤하면 다음 방을 불러와요 | Loading rooms / You've seen all rooms / Scroll to load more rooms |
| `cowatch.lobby.error` / `.moreError` / `.retry` | 방 목록을 불러오지 못했어요 / 방을 더 불러오지 못했어요 / 다시 시도 | Couldn't load rooms / Couldn't load more rooms / Try again |
| `cowatch.lobby.empty.none` / `.noneDescription` / `.firstRoom` | 아직 열린 방이 없어요 / 첫 방을 만들고 링크를 친구에게 보내 보세요. 같은 회차를 보는 사람이 모이면 채팅이 시작돼요. / 첫 방 만들기 | No open rooms yet / Create the first room and send the link to friends. Chat starts when people watching the same episode join. / Create the first room |
| `cowatch.lobby.empty.filtered` / `.reset` | 조건에 맞는 방이 없어요 / 조건 초기화 | No rooms match your filters / Reset filters |
| `cowatch.lobby.empty.filteredWithQuery` / `.queryDescription` / `.clearSearch` | ‘{{q}}’{{ro}} 열린 방이 없어요 / 같이보기는 운영자가 고른 작품만 열 수 있어요. 목록에 있는 작품이라면 직접 방을 만들어 보세요. / 검색 지우기 | No open rooms for ‘{{q}}’ / Rooms can only be opened for titles our team has picked. If the anime is on the list, create a room yourself. / Clear search |
| `cowatch.lobby.shelf.title` / `.description` | 이 작품들로 방을 열 수 있어요 / 같이보기는 선별된 작품만 지원해요. 작품을 누르면 방 만들기가 바로 열려요. | You can open a room for these titles / Only selected titles are supported. Pick a title to start creating a room. |
| `cowatch.lobby.shelf.more` / `.end` | {{count}}개 더 보기 / 더 많은 작품을 추가할 예정이에요 | Show {{count}} more / More titles are on the way |
| `cowatch.lobby.shelf.create` (덮개 알약) / `.createWith` (작품 버튼 접근 이름) | 이 작품으로 방 만들기 / {{title}}{{ro}} 방 만들기 | Create a room for this title / Create a room for {{title}} |
| `cowatch.lobby.shelf.loading` / `.moreError` | 작품을 불러오는 중 / 작품을 더 불러오지 못했어요 | Loading titles / Couldn't load more titles |
| `cowatch.lobby.mobileNotice` | 같이보기는 PC 크롬에서 쓸 수 있어요. 여기서는 열린 방을 둘러볼 수 있고, 참여는 PC에서 해 주세요. | Watch together works in desktop Chrome. You can browse open rooms here and join from a computer. |
| `cowatch.room.join` / `.joinLabel` | 참여하기 / {{title}} 참여하기 | Join / Join {{title}} |
| `cowatch.room.live` / `.private` / `.guide` / `.noGuide` | LIVE / 비번방 / 가이드 있음 / 가이드 없음 | LIVE / Private / Guide / No guide |
| `cowatch.room.viewers` (보이는 알약 글씨) | {{count}}명 | {{count}} |
| `cowatch.room.viewersLabel_one` / `_other` (숨긴 글씨) | 시청자 {{count}}명 / 시청자 {{count}}명 | {{count}} viewer / {{count}} viewers |
| `cowatch.room.hostLine` / `.started` / `.startedJustNow` | 방장 {{nickname}} · {{started}} / {{time}} 시작 / 방금 시작 | Host {{nickname}} · {{started}} / Started {{time}} / Started just now |
| `cowatch.room.now` / `.nowWithSeason` | 지금 {{episode}}화 / 지금 시즌 {{season}} · {{episode}}화 | Now ep. {{episode}} / Now S{{season}} · ep. {{episode}} |
| `cowatch.room.range` / `.rangeCross` / `.rangeUnknown` | 시즌 {{season}} · {{start}}~{{end}}화 / 시즌 {{s1}} {{e1}}화 → 시즌 {{s2}} {{e2}}화 / 회차 정보 없음 | S{{season}} · ep. {{start}}–{{end}} / S{{s1}} ep. {{e1}} → S{{s2}} ep. {{e2}} / Episode info unavailable |
| `cowatch.room.animeUnknown` | 작품 정보 없음 | Anime info unavailable |
| `cowatch.spotlight.eyebrow` / `.title` | 같이보기 / 지금 가장 많이 보는 방 | Watch together / Most-watched rooms now |
| `cowatch.spotlight.viewAll` / `.viewAllShort` | 방 전체 보기 → / 전체 보기 → | See all rooms → / See all → |
| `cowatch.spotlight.participants` | {{count}}명 참여 중 | {{count}} watching |
| `cowatch.spotlight.ranking` / `.carousel` / `.prev` / `.next` | 순위 목록 / 방 캐러셀 / 이전 방 / 다음 방 | Top rooms / Room carousel / Previous room / Next room |
| `nav.cowatch`(기존 키) | 같이보기 | Watch together(유지) |
| `auth.login.cowatchLobby.title` / `.subtitle` (진입 로그인 창 기본 상태의 제목·부제) | 로그인하고 같이보기를 시작해요 / 로그인하면 방을 만들거나 열린 방에 바로 참여할 수 있어요 | Log in to use Watch Together / Once you log in, you can create a room or join an open one right away |

### 3.8 환경 변수·배포

- 값의 원천은 환경 변수 이름 그대로(`VITE_COWATCH_API_BASE_URL`·`VITE_COWATCH_EXTENSION_ID`)이고, `vite.config.ts`가 `loadEnv(mode, process.cwd(), 'VITE_')`(`.env*` 파일과 워크플로 env를 함께 읽는다)로 받아 define 상수 `__YRIS_COWATCH_API_BASE_URL__`·`__YRIS_COWATCH_EXTENSION_ID__`로 넘긴다. `loadEnv`는 모드와 상관없이 `.env`와 프로세스 환경의 `VITE_*`를 합치므로, define 계산은 mode로 가른다 — `test`·`development`는 env를 읽지 않고 아래 기본값을 강제하고, `live`·`production`만 읽은 값을 쓰며 비어 있으면 모드별 기본값을 쓴다. 그래야 배포 job의 `npm test`나 개발자 PC의 env 파일 값이 Vitest·목 dev·E2E에 섞이지 않는다(기존 `VITE_API_BASE_URL`은 `test.env`가 덮어써서 이 문제가 없었다).

| 모드 | cowatch 주소 | 확장 ID |
|---|---|---|
| `test`(Vitest) | `http://localhost:3001`(core 3000과 다른 오리진 — 테스트가 요청 오리진으로 대상을 가린다) | 고정 테스트 확장 ID |
| `development`(`npm run dev` — 목 dev·Playwright E2E) | `''`(MSW가 오리진을 가리지 않는다) | 고정 테스트 확장 ID |
| `live`(`npm run dev:live`) | `.env.live`에 적은 cowatch 로컬 주소(`/v1` 프록시가 core로 가므로 직접 적는다) | `.env.live`에 적은 개발용 ID, 없으면 고정 테스트 확장 ID |
| `production`(배포) | 워크플로 env | 워크플로 env, 기본값 없음(비면 배포 검증이 끊는다) |

- 고정 테스트 확장 ID는 32자 a~p 형식의 가짜 값 하나를 `vite.config.ts` 상수로 둔다. FDH-261의 확장 확인·E2E는 이 배선을 쓴다. 기존 `test.env`의 `VITE_API_BASE_URL`은 그대로 둔다.
- `vite-env.d.ts`에 세 define 상수(`__YRIS_COWATCH_ENABLED__`·`__YRIS_COWATCH_API_BASE_URL__`·`__YRIS_COWATCH_EXTENSION_ID__`) 선언. `.env.example`에 두 변수의 설명과 칸을 둔다 — 값은 `.env`가 아니라 `.env.live`(gitignore `.env.*`에 걸림)에 적는다고 안내하고, dev:live는 cowatch 로컬 주소(room-core의 로컬 포트 — §6), 확장 ID는 B-04 개발 값(비우면 고정 테스트 ID).
- `deploy.yml`의 빌드 스텝과 인라인 검증 스텝의 스텝 수준 `env:`에 `VITE_COWATCH_API_BASE_URL: https://cowatch.yris.live`, `VITE_COWATCH_EXTENSION_ID`(스토어 ID — 전달 전 빈 값), `YRIS_COWATCH_ENABLED: 'false'`를 둔다. 워크플로 수준 `env:`에 두지 않는다 — 같은 job의 `npm test`에 실리지 않게 하기 위해서다(define 분기와 두 겹). 인라인 검증 스텝은 스위치가 `'true'`일 때 `dist/assets`에서 cowatch 오리진을 찾고, 확장 ID가 비어 있지 않으며 그 값이 `dist/assets`에 인라인됐는지(`grep -rq "$VITE_COWATCH_EXTENSION_ID" dist/assets/`) 확인해, 어긋나면 배포를 끊는다.
- 목 고정 데이터 `mocks/cowatch-rooms.ts`(공용 모듈): 방 요약(계약 4-2) 모양의 LIVE 30개 — 계약 8-1의 R1·R2(ID·방장 그대로, 방장 `nicknameCode`는 `#` 없는 6자리)를 포함한다. 구성은 공개 26·비번 4(R2 포함), 진격의 거인(A1 — `cowatchTitleId` 17·`animeId` 9, 회차는 TMDB 시즌 2의 1~12화·`cowatchEpisodeId` 4127~4138) 12개 = 공개 10(R1 포함)·비번 2, 공개방만 있는 작품 하나다. R2는 A2(`cowatchTitleId` 23·`animeId` null — 「가이드 없음」 카드)이고, A2 회차 1~3의 `cowatchEpisodeId`는 room-core 대체 구현(`FixedCatalogClient`)이 정한 2301~2303을 그대로 쓴다. A1·A2는 시즌이 하나뿐이라 시즌을 걸치는 방은 목에만 있는 TMDB 시즌 1·2짜리 작품의 공개방으로 둔다. 정렬상 위치도 고정한다 — 시청자 수는 20개 방이 서로 다른 1 이상 값이고 나머지 10개(모두 공개방)가 0이다. R1은 시청자 많은 순 1위, 생성 시각은 R2가 가장 최근(최신순 1위)이고 R1이 그다음(2위)이다. 이 구성에서 케이스 5(진격 공개 10)·10(시청자 0 방이 기본 정렬 첫 페이지 21~24번째)·11(카드 30)·21(공개방만 있는 작품)·44(공개 탭 둘째 페이지 2개)가 성립하고, FDH-261의 R1·R2 카드 케이스(어느 조건에서든 R1·R2가 첫 페이지)와 생성 뒤 새 방 카드(시청자 0 중 가장 최근이라 기본 정렬 21번째)도 성립한다. 작품명은 `{ko, en}`(진격의 거인은 두 언어, A2는 `en` null)이고, 커버는 `mocks/handlers.ts` 선례의 `public/covers` 상대 경로와 null을 섞는다. 모듈은 방 배열과 `addMockRoom`(시청자 0·생성 시각 지금으로 더한다)·`resetMockCowatchRooms`를 내보내고, 리셋은 `test/setup.ts` afterEach에 더한다. FDH-261의 단건·입장·생성 핸들러는 이 모듈을 읽어 로비에 보이는 어떤 방이든 단건이 404가 되지 않게 한다.
- `mocks/handlers.ts`에 `*/v1/visitors/rooms` 한 벌: 위 모듈의 LIVE 방에 lobby §3 규칙대로 `visibility`(대문자)·`cowatchTitleId`·`title`(방제와 두 언어 작품명)·`sort`·커서(목 내부는 오프셋 문자열)·24개·`facets`(전체 기준, 작품마다 `animeId` — A1은 9, A2는 null)를 적용한다. 모르는 값은 400 `invalid-request`.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 비회원 첫 진입 | 비로그인, `/cowatch` | 카드 24개에 커버(`alt=""`)·방제·현재 회차·회차 범위·작품명 줄(회차 줄 아래, 한 줄 말줄임)·방장 줄·시청자 수·잠금(비번방) 표시, 요청 오리진 = cowatch 주소, `Authorization` 없음. 진입 로그인 창(케이스 74)과 상관없이 카드가 그려짐 | FR-4, FR-11, US-4-1 |
| 2 | 로그인 사용자 | 로그인 상태로 진입 | 같은 요청(토큰 없음, `credentials` omit) | FR-11 |
| 3 | 방 종류 탭 | 「비번방」 탭 클릭 → 새로고침 | 주소 `visibility=private`, 요청 `visibility=PRIVATE`, 새로고침 뒤 같은 탭 선택 | FR-4 |
| 4 | 작품 필터 | 작품 드롭다운 열기 → 「진격의 거인」 선택 → 「작품 전체」 | 후보가 `facets` 순서, 후보에 방 수 글자 없음, 주소·요청에 `cowatchTitleId=17` 반영, 트리거 글씨 「진격의 거인」 / 해제 시 빠짐 | FR-4, US-4-2 |
| 5 | 작품 + 방 종류 | 30개 중 진격 12개, 작품 진격 + 「공개」 탭 | 진격 공개방만 보임 | FR-4, US-4-2 |
| 6 | 검색 | 「정주행」 입력, 300ms 대기 | `title=정주행` 요청 1회, 필터와 함께 적용 | FR-4, US-4-3 |
| 7 | 검색 입력 경계 | IME 조합 중 / 입력을 모두 지움 / 앞뒤 공백 포함 51자(걷은 뒤 50자) / 51 코드 포인트 / 「진격의 」(뒤 공백)을 친 채 300ms 멈춤 | 요청 없음 / `title` 빠짐 / 요청 나감 / 요청·주소 그대로, 길이 안내 보임(입력 `aria-invalid`) / 주소 `title=진격의`, 입력칸에 뒤 공백이 남음 | FR-4 |
| 8 | 정렬 | 정렬 드롭다운에서 세 값을 차례로 고름 | `sort` 3값 요청, 기본(시청자 많은 순)은 주소에 없음, 조건 변경 이동 뒤 `window.scrollTo` 호출 0회(인자 무관 — 라우터는 객체 인자로 부른다) | FR-4, US-4-4 |
| 9 | 잘못된 주소 값 | `sort=foo`·`visibility=x`·`cowatchTitleId=abc`·`cowatchTitleId=0`·51자 `title` | 모두 기본값으로 요청, 400 요청 없음 | FR-4 |
| 10 | 시청자 0 방 | 시청자 0인 방 | 알약 「0명」, 읽히는 이름 「시청자 0명」인 카드로 보임 | FR-4, SD-4 |
| 11 | 다음 페이지 | 30개, 목록 끝 감시 요소 교차 | 직전 `nextCursor`로 요청, 카드 30개 | FR-4, ARCH §5.5 |
| 12 | 중복 제거 | 둘째 페이지에 첫 페이지 `roomId` 하나가 다시 옴 | 그 방은 한 번만, 첫 페이지 자리 유지 | FR-4, ARCH §6 D-2 |
| 13 | 끝 | `nextCursor` null / 서버가 직전과 같은 커서를 돌려줌 | 끝 줄, 추가 요청 없음 / 끝 줄, 관측 로그 1줄 | FR-4 |
| 14 | 늦은 다음 페이지 | 둘째 페이지 응답 500ms 지연(가짜 타이머) | 300ms 뒤 하단 스켈레톤 1행(`role=status` 「방을 불러오는 중」), 도착 뒤 사라짐 | FR-4, ARCH §5.5 |
| 15 | 다음 페이지 실패 | 둘째 페이지 500 → 「다시 시도」 | 받은 24개 유지 + 실패 줄 / 같은 커서로 재요청 | FR-4, ARCH §5.5 |
| 16 | 다음 페이지 400 | 둘째 페이지 400 `invalid-request` / 복구 뒤 둘째 페이지가 또 400 / `retry` 함수(운영 설정)에 400·500 | 첫 페이지부터 다시 요청(커서 없음), 같은 커서 재요청 없음 / 실패 줄, 추가 첫 페이지 요청 없음 / 400은 재시도 안 함, 500은 1회 | FR-4 |
| 17 | 첫 페이지 로딩 | 첫 진입 / 탭 변경 / 작품 변경 / 정렬 변경(응답 지연) / 검색 응답 대기 중 탭 변경 | 다섯 다 카드 스켈레톤(`role=status` 「방을 불러오는 중」)·방 수 줄 「방을 불러오는 중」, 라우터 스피너 없음, 이전 카드·검색 진행 표시 없음 | FR-4 |
| 18 | 검색 로딩 | 결과가 보이는 상태에서 검색어 변경(응답 지연) | 이전 카드 유지 + 검색 진행 표시(`role=status` 「검색 중」), 빈 상태 안내 없음 | FR-4 |
| 19 | 첫 페이지 실패 | 첫 페이지 500 / 네트워크 오류 / 필수 필드 빠진 응답 | 목록 자리에 인라인 오류 + 「다시 시도」(`role=alert`), 검색·탭·작품·정렬 조작 가능, 탭을 바꾸면 곧바로 재요청 | FR-4 |
| 20 | 열린 방 없음 | 조건 없음, 0개 | 안내 띠(「아직 열린 방이 없어요」·설명·「첫 방 만들기」)와 그 아래 작품 칸(케이스 81), 방 수 줄 「지금 열려 있는 방 0개」 | FR-4, SD-18 |
| 21 | 조건 결과 없음 | 「비번방」 탭 + 공개방만 있는 작품 / 검색어 「없는방」 / 주소 `cowatchTitleId`에 열린 방 없음 | 「조건에 맞는 방이 없어요」 + 「조건 초기화」 하나(「방 만들기」 없음) / 「‘없는방’으로 열린 방이 없어요」·설명·「검색 지우기」 하나(「조건 초기화」 없음) / 첫째와 같고 작품 라벨 「선택한 작품」. 「조건 초기화」 누르면 `visibility`·`cowatchTitleId`·`title`만 빠짐 | FR-4 |
| 22 | 닉네임 없음 | `host.nickname` null | 방장 줄이 「n분 전 시작」만(「방장」 접두·코드 없음), 화면 정상 | FR-4, FR-9 |
| 23 | 지원 목록에서 빠진 작품 | `anime.title`의 `ko`·`en`·`anime.animeId`·`coverAssetUrl`·`bannerAssetUrl` null, 회차 `season`·`episode` null(`cowatchEpisodeId`는 있음) | 파싱 성공, 「작품 정보 없음」·커버 자리표시·「회차 정보 없음」·「가이드 없음」, 현재 회차 칩 숨김 | FR-4 |
| 24 | 계약 1-2 | 모르는 `visibility` 값·여분 필드 | 파싱 성공, 잠금 표시 없음 | FR-4 |
| 25 | 회차 표기 | 한 시즌 방(범위 1~4, 지금 3) / 시즌을 걸치는 방(시즌1 5 → 시즌2 4, 지금 시즌2 3) | 「지금 3화」·「시즌 1 · 1~4화」 / 「지금 시즌 2 · 3화」·「시즌 1 5화 → 시즌 2 4화」, 회차 제목 외 정보 없음 | FR-4, NFR-5 |
| 26 | 카드 표시 | 비번방 / `anime.animeId` null(A2) / `anime.animeId` 있음(A1) | 잠금 표시 / 「가이드 없음」 / 「가이드 없음」 없음 | FR-4, US-3-5 |
| 27 | 모바일 | 375 폭 | 안내 띠(「같이보기는 PC 크롬에서 쓸 수 있어요. …」)가 제목보다 앞에 있음(설명 줄 숨김·열 수·조건 줄 배치는 수동 확인) | FR-4 |
| 28 | 영어 | 표시 언어 영어, 방 1개 / 여러 개 | 로비·블록 UI 문구가 en 번들 값, 방제는 원문·작품명은 `en` 값(없으면 `ko`), 방 수 「1 open room」 / 「n open rooms」 | FR-4, FR-12 |
| 29 | 앱 안 캐시 | 로비 → 메인 → 30초 안 로비 / 30초 뒤 / 스크롤이 목록 끝으로 복원된 채 30초 뒤 재진입 | 로비 키 요청(블록 파라미터 제외) 0회 / 받아 둔 페이지 수만큼 재요청 / 그 재조회가 끝난 뒤에만 다음 페이지 요청 | FR-4, ARCH §6 D-2 |
| 30 | 브라우저 캐시 우회 | 로비 요청 | `fetch` 옵션 `cache: 'no-cache'` | ARCH §6 D-2 |
| 31 | 메인 블록 | 공개방 7개 + 비번방 | 시청자 많은 순 공개방 5개, lg 이상 큰 카드 + 1~5위 목록, 목록 항목 누르면 큰 카드 교체 | FR-12, US-4-6, SD-16 |
| 32 | 메인 블록 개수 | 공개방 3개 / 공개방 0개(비번방만) | 3개 / 블록·구분선 없음, 이어보기·큐레이션 정상 | FR-12, SD-16 |
| 33 | 메인 블록 격리 | 블록 요청 500 / 네트워크 오류 / 응답 지연 | 앞의 둘은 블록 머리 아래 인라인 오류(`role=alert` 「방 목록을 불러오지 못했어요」) + 「다시 시도」·구분선, 「다시 시도」를 누르면 스켈레톤 뒤 방 카드 / 셋째는 도착 전 블록 자리에 머리 + 스켈레톤(`role=status` 「방을 불러오는 중」), 도착 뒤 방 카드. 셋 다 이어보기·큐레이션 정상, 메인 본문 오류 화면 없음 | FR-12 |
| 34 | 메인 미리 요청 | 로그인 확인(refresh) 응답을 지연시킨 채 메인 진입 | refresh 응답 전에 블록 요청이 나감 | FR-12 |
| 35 | 캐러셀 | 768·375 폭, 5개 | 「방 캐러셀」 영역에 슬라이드 5개와 「이전 방」(`disabled`)·「다음 방」 버튼. 슬라이드마다 방 주소 링크 1개(이름 = 방제)와 「{방제} 참여하기」 버튼 2개(md 이상 모양의 링크 밖 버튼·md 미만 모양의 카드 전체 버튼 — 폭별로 하나만 보이는 것, 한 장 폭 슬라이드·양옆 띠·스와이프는 수동 확인) | FR-12, SD-16 |
| 36 | 메인 이동 | 「방 전체 보기」 / 큰 카드 본문 클릭 / 큰 카드 「참여하기」 클릭 | `/cowatch` / 방 주소(FDH-261 전에는 `/cowatch`), 입장 요청 0회 / 방 주소 이동 없이 공용 핸들러 1회(케이스 69) | FR-12 |
| 37 | 래퍼 대상 | `apiRequest` core 요청 / cowatch 요청 | core 오리진·`credentials` include / cowatch 오리진·omit | ARCH §3 Frontend |
| 38 | 401 복구 | 인증 cowatch 요청 401 `unauthenticated` → refresh 성공 | refresh는 core 1회, 재전송은 cowatch 1회 | ARCH §3 Frontend |
| 39 | 공개 스위치 꺼짐 | `isCowatchEnabled` false | `/cowatch` 준비중 페이지·메인 배너 그대로, cowatch 요청 0회 | ARCH §11 |
| 40 | 배포 검증 | 스위치 `'true'` 빌드 / 확장 ID 빈 값으로 켠 빌드 / 확장 ID가 env에는 있으나 번들에 없음 / 꺼진 빌드 | 인라인 검증 통과(확장 ID를 읽는 코드가 FDH-261로 들어온 뒤. 이 PR만으로는 ID를 쓰는 곳이 없어 번들러가 버리므로 켠 빌드도 중단된다 — 확장 확인 없는 공개를 막는 것이라 맞는 동작이다) / 배포 중단 / 배포 중단 / 검증 건너뜀 | ARCH §3 Frontend |
| 41 | 헤더 | 헤더 「같이보기」 링크 클릭 | 로비 이동, ko 문구 「같이보기」 | FR-4 |
| 42 | 버튼 자리 | 로비 | 「방 만들기」·카드마다 「{방제} 참여하기」 이름의 버튼 보임(동작은 FDH-261) | FR-4 |
| 43 | 반출 | 검색·필터 요청 중 반복 커서·블록 실패 관측 로그 캡처 | 로그에 검색어·필터 값 없음 | SD-9 |
| 44 | E2E | 비회원이 로비 진입 → 진입 로그인 창을 Esc로 닫기 → 「공개」 탭 → 끝까지 스크롤 | 로비 문구 로그인 창이 뜨고 닫힘, 공개방 카드와 둘째 페이지 카드가 보임 | FR-4, FR-11, US-4-1 |
| 45 | 빈 페이지 이어 받기 | 둘째 페이지 `items: []` + `nextCursor` 있음, 감시 요소 교차 유지 | 셋째 페이지를 자동 요청, 끝 줄 없음 | FR-4, ARCH §5.5 |
| 46 | 첫 페이지가 빈 채 커서 | 첫 페이지 `items: []` + `nextCursor` 있음 | 빈 상태 없음, 스켈레톤 유지, 둘째 페이지 자동 요청 뒤 카드 | FR-4 |
| 47 | 큰 카드 선택 유지 | 5위 선택 뒤 재조회로 공개방 3개로 줄어듦 | 큰 카드가 1위, 메인 정상 | FR-12 |
| 48 | 조건 유지 | 비번방 탭·작품·정렬이 걸린 상태에서 검색 / 지우기 / 입력 뒤 300ms 안에 탭 클릭 | 세 조건 유지 / 세 조건 유지 / 주소에 탭과 검색어가 모두 반영 | FR-4 |
| 49 | 포커스 | 첫 페이지 실패 「다시 시도」 / 「조건 초기화」 / 다음 페이지 「다시 시도」 / 「검색 지우기」 | 앞의 세 경우 포커스가 목록 영역(body 아님) / 검색 입력칸 | FR-4 |
| 50 | 뒤로 가기 | 공개 탭 → 비번방 탭 → 뒤로 가기 / 검색어가 걸린 주소로 뒤로 가기 | 주소 `visibility=public`, 공개 카드 즉시 표시(로비 요청 0회) / 입력칸 값 = 주소 `title` | FR-4 |
| 51 | 작품 후보 유지 | 탭 전환 응답 지연 중 작품 선택 열기 | 직전 후보 목록 그대로 | FR-4 |
| 52 | 창 복귀 | 30초 지난 뒤 창 포커스 | 받아 둔 페이지 수만큼 재요청 | FR-4, ARCH §6 D-2 |
| 53 | 블록 카드 null 표시 | 블록 공개방에 `anime.title` 두 언어 null·`bannerAssetUrl` null·`host.nickname` null·회차 번호 null | 작품명 자리 「작품 정보 없음」·커버 자리표시·방장 줄 「n분 전 시작」만·현재 회차 칩 없음(메인 카드에는 회차 범위가 없다), 메인 정상 | FR-12, NFR-5 |
| 54 | 환경 값 | 프로세스 환경에 `VITE_COWATCH_API_BASE_URL=https://cowatch.yris.live`·임의 확장 ID를 둔 채 Vitest / 같은 조건으로 `npm run dev` | cowatch 주소 `http://localhost:3001`·고정 테스트 확장 ID / dev 서버가 내려주는 `lib/cowatch-launch.ts` 변환 결과에 고정 테스트 확장 ID가 있음 | ARCH §3 Frontend |
| 55 | 작품명 언어 | ko 화면·en 화면에서 A1(두 언어)·`en` null 작품·두 언어 null 방의 로비 카드 작품명 줄·커버 자리표시·메인 블록·작품 후보 / 로비를 연 채 표시 언어 변경 | ko 화면은 `ko` 값, en 화면은 `en` 값이고 `en` null 작품은 `ko` 값, 두 언어 null은 「작품 정보 없음」, 후보 라벨도 같은 규칙 / 로비 요청 없이 작품명만 바뀜 | FR-4, FR-12 |
| 56 | 작품 커버 | `coverAssetUrl` 있는 로비 카드 / null / 이미지 `error` 발화 / 메인 큰 카드·캐러셀 카드 | `<img>` `src` = 받은 값 그대로·`alt=""`·`loading="lazy"` / `<img>` 없이 작품명 자리표시 / 자리표시로 바뀜, 카드 정상 / 큰 카드 `<img>`에 `loading="lazy"` 없음·캐러셀 카드는 있음 | FR-4, FR-12 |
| 56a | 배너·목록 포스터 자리 | `coverAssetUrl` A·`bannerAssetUrl` B인 방 / `bannerAssetUrl` null·`coverAssetUrl` A | 로비 카드·순위 썸네일 `src` = A, 메인 큰 카드·캐러셀 카드 `src` = B / 큰 카드는 자리표시(화면은 A로 대체하지 않음 — 대체는 서버) | FR-4, FR-12, FDH-230 SD-25 |
| 57 | 정렬 드롭다운 | 트리거 클릭 → 아래 화살표 → Enter / 다시 열고 Esc | 트리거 글씨 「시청자 많은 순」, 열면 `listbox`에 세 항목·지금 값 `aria-selected`, Enter로 「시청자 적은 순」 선택 뒤 닫히고 포커스 트리거·주소 `sort=viewer_count_asc` / 닫히고 주소 그대로 | FR-4, US-4-4 |
| 58 | 작품 목록 검색 | 작품 드롭다운 열기 → 「진격」 입력 / 「없는작품」 입력 / 닫고 다시 열기 | 열 때 포커스가 검색칸, 「작품 전체」와 「진격의 거인」만 남음, 로비 요청 0회 / 「작품 전체」와 「찾는 작품이 없어요」 / 검색칸 빈 값·후보 전부. 목록 맨 아래 안내 「같이보기는 운영자가 고른 작품만 열 수 있어요.」 | FR-4, US-4-2 |
| 59 | 가이드 태그 | 작품 드롭다운 열기(A1 `animeId` 9, A2 `animeId` null) | A1 후보 옆 「가이드 있음」, A2 후보 옆 「가이드 없음」, 두 후보 모두 방 수 없음 | FR-4 |
| 60 | 검색 결과 없음 | 비번방 탭 + 검색어 「나루토」 0개 → 「검색 지우기」 / 검색어 「없는방」 / 「서울」 / 「abc」 | 「‘나루토’로 열린 방이 없어요」·설명·「검색 지우기」 하나 → 주소에서 `title`만 빠지고 탭 유지, 입력칸 빔·포커스 입력칸 / 「‘없는방’으로 …」 / 「‘서울’로 …」 / 「‘abc’로 …」 | FR-4, US-4-3 |
| 61 | 모바일 방 만들기 숨김 | 375 폭 | 탭 줄에 「방 만들기」 없음, 카드 「참여하기」는 있음(수동 확인 — 폭 스크린숏) | FR-4 |
| 62 | 방 수 줄 | 조건 없음 30개 / 검색어 「진격」 / 비번방 탭만 | 「지금 열려 있는 방 30개」 / 「검색 결과 n개」 / 「지금 열려 있는 방 n개」(n = `total`) | FR-4 |
| 63 | 스크롤 안내 | 다음 커서 있음 / 끝(`nextCursor` null) / 다음 페이지 실패 | 목록 아래 「스크롤하면 다음 방을 불러와요」 / 안내 없음·끝 줄 / 안내 없음·실패 줄 | FR-4 |
| 64 | 방장 줄 | 닉네임 「유하」·12분 전 생성 / 30초 전 생성 | 「방장 유하 · 12분 전 시작」 / 「방장 유하 · 방금 시작」 | FR-4, FR-9 |
| 65 | 메인 큰 카드 | 공개방 5개, 순위 목록 영역 | 큰 카드 링크 하나(이름 = 방제) 안에 「LIVE」·시청자 수·현재 회차 칩·작품명·방제·방장 줄, 링크 밖 형제로 「{방제} 참여하기」 버튼(링크 안에 버튼 없음), 회차 범위·「가이드 없음」·잠금 없음, 영역 안 버튼은 순위 항목 5개와 「참여하기」 1개 | FR-12, US-4-6 |
| 66 | 순위 행 | 공개방 5개, 2위 항목 클릭 | 항목마다 순번·썸네일(`alt=""`)·방제·「작품명 · n명 참여 중」, 2위 `aria-pressed=true`·큰 카드가 2위 방 | FR-12, SD-16 |
| 67 | 메인 블록 1개 | 공개방 1개 | 순위 목록 영역에 큰 카드만(순위 항목 없음), 방 캐러셀 영역에 카드 1장·이전·다음 버튼 없음 | FR-12, SD-16 |
| 68 | 캐러셀 버튼 | 5개, 「다음 방」 1회 / 「다음 방」 4회 | 「이전 방」 활성 / 「다음 방」 `disabled`, 「이전 방」 활성 | FR-12, SD-16 |
| 69 | 메인 즉시 참여 | 로그인, 공개방 5개, 순위 목록 영역의 큰 카드 「{방제} 참여하기」 클릭 / 2위 항목으로 바꾼 뒤 클릭 | 공용 핸들러 1회(인자 = 1위 방 요약·`'main'`), 방 주소 이동 없음 / 인자 = 2위 방 요약. FDH-261 뒤: 입장 1회·`open-room` 1회·방 주소 3e | FR-12, FR-2 |
| 70 | 메인 비회원 참여 | 비로그인, 큰 카드 「참여하기」 클릭 | 공용 핸들러 1회(케이스 69와 같은 인자). FDH-261 뒤: 단건·입장 요청 0회, 1h 문구 로그인 창, 복귀 기록 `/cowatch/rooms/{roomId}` | FR-12, FR-11 |
| 71 | md 미만 카드 전체 탭 | 375 폭, 방 캐러셀 영역의 md 미만 모양 카드 전체 버튼 클릭 | 공용 핸들러 1회(인자 = 그 방 요약·`'main'`), 카드에 방 주소 링크·보이는 「참여하기」 글씨 없음. FDH-261 뒤: PC 크롬 계열 아님이면 W10b, 비회원이면 로그인 창 | FR-12 |
| 72 | 메인 확장 확인 시점 | 세션 미확정 채 메인 진입 → 확정, 블록 5개 / 블록 0개 / 블록 500 / 블록 응답 지연 중 | 확장 확인 훅 호출이 세션 확정·방 카드 표시 뒤 1회 / 0회 / 0회(「다시 시도」로 카드가 뜨면 그때 1회) / 스켈레톤 동안 0회 | FR-12, FR-6 |
| 73 | 메인 대기 자리 | 세션 확정·부트스트랩 도착, 블록 응답 지연 → 5개 도착 / 0개 도착 | 블록 자리에 머리 + 스켈레톤이 이어보기·큐레이션보다 위에 있음 → 스켈레톤이 방 카드로 바뀜(폭별 높이 유지는 375·768·1440 스크린숏으로 확인) / 블록·구분선 없음, 이어보기·큐레이션 정상 | FR-12 |
| 74 | 비회원이 로비에 들어오면 로비 문구의 로그인 창이 뜨고 로비 주소로 복귀 기록을 남긴다 | 비로그인, `/cowatch?visibility=public` | 세션 확정 뒤 제목·부제가 `auth.login.cowatchLobby.*`인 로그인 창, 복귀 기록 `/cowatch?visibility=public` | FR-11, US-4-1, FDH-28 SD-2 |
| 75 | 창을 닫으면 복귀 기록이 없고 로비 카드가 그대로 보이며, 조건을 바꿔도 다시 뜨지 않는다 | 74의 창을 Esc로 닫기 → `visibility=private`로 이동 | 복귀 기록 없음, 카드 보임 / 로그인 창 없음 | FR-11, SD-13, FDH-28 SD-2 |
| 76 | 로비를 떠났다 다시 들어오면 다시 뜬다 | 창을 닫은 뒤 `/` → `/cowatch` | 로비 문구 로그인 창이 다시 뜸 | FR-11, FDH-28 SD-2 |
| 77 | 창이 떠 있는 채 로비를 떠나면 창이 닫히고 복귀 기록이 없다 | 창이 뜬 채 `/`로 이동 | 대화 상자 없음, 복귀 기록 없음 | FR-11, FDH-28 SD-2 |
| 78 | 로그인 사용자에게는 뜨지 않는다 | 로그인, `/cowatch` | 카드 보임, 대화 상자 없음 | FR-11 |
| 79 | 만들기 주소로 들어오면 만들기 자리의 같이보기 로그인 창만 뜬다 | 비로그인, `/cowatch?create=1` | 1h 문구(`auth.login.cowatch.*`) 로그인 창, 로비 문구 없음, 복귀 기록 `/cowatch?create=1` | FR-11, FDH-28 SD-2 |
| 80 | 방 주소로 들어오면 방 로그인 창만 뜨고, 닫혀 로비로 내려와도 로비 창은 뜨지 않는다 | 비로그인, `/cowatch/rooms/R1` → Esc | 1h 문구 로그인 창, 로비 문구 없음 / 주소 `/cowatch`, 대화 상자·로비 문구 없음 | FR-11, FDH-28 SD-2 |
| 81 | 조건 없이 열린 방이 0개면 안내 띠와 첫 방 만들기를 두고, 그 아래 작품을 서버 순서대로 12개 보인다 | 조건 없음, 방 0개, 작품 39개(커버 주소 있는 작품·null·칸 없는 작품 섞음), 작품 목록 응답 지연 → 도착 | 지연 동안 띠 + 작품 칸 스켈레톤(`role=status` 「작품을 불러오는 중」) → 칸 제목 「이 작품들로 방을 열 수 있어요」·설명, 작품 버튼 12개가 응답 순서대로, 「12개 더 보기」. 작품 목록 요청 `page=1` 1회·`Authorization` 없음. 커버 주소가 있으면 그 그림, null·없으면 작품명 자리표시 | FR-4, SD-18, SD-19 |
| 82 | 작품이 12개 이하면 더 보기 없이 작품을 더할 예정이라는 끝 줄을 둔다 | 작품 5개 | 작품 5개, 「더 보기」 없음, 끝 줄 「더 많은 작품을 추가할 예정이에요」 | SD-19 |
| 83 | 더 보기를 누를 때마다 목록 아래로 12개씩 늘고, 다음 쪽은 받아 둔 작품을 넘을 때만 받는다 | 작품 39개(20·19로 두 페이지) → 「더 보기」 → 다시 「더 보기」 | 24개·`page=2` 요청 1회·초점 「더 보기」, 끝 줄 없음 → 36개·추가 요청 0회·버튼 「3개 더 보기」 | SD-19 |
| 84 | 마지막 작품까지 보이면 더 보기 자리에 끝 줄이 생기고 초점은 새로 보인 첫 작품으로 간다 | 83 뒤 「3개 더 보기」 | 39개, 「더 보기」 없음, 끝 줄, 초점이 37번째 작품 버튼, 작품 목록 요청 합계 2회 | SD-19 |
| 85 | 다음 쪽을 받지 못하면 늘리지 않고 실패 안내와 다시 시도를 두며, 다시 시도하면 늘린다 | `page=2` 500 → 「다시 시도」(그때는 200) | 12개 유지, 「작품을 더 불러오지 못했어요」·「다시 시도」, 끝 줄 없음, 초점 작품 칸 영역 → 24개, 「12개 더 보기」 | SD-19 |
| 86 | 가이드 있음 태그는 이은 가이드 작품이 있는 작품에만 붙는다 | `animeId` 11인 작품·null인 작품 | 앞 작품만 「가이드 있음」, 뒤 작품은 태그 없음(「가이드 없음」도 없음) | SD-18 |
| 87 | 작품을 누르면 그 작품이 골라진 방 만들기 창이 열린다 | 로그인, 「나 혼자만 레벨업」(`cowatchTitleId` 27) 누름 | 주소 `/cowatch?create=1`, 만들기 모달 작품 칸 「나 혼자만 레벨업」, 보관본 `cowatchTitleId` 27 | FR-1, SD-21 |
| 88 | 비회원이 작품을 누르면 이동 없이 로그인 창과 복귀 기록을 남기고, 고른 작품은 같은 탭에 남는다 | 비로그인(진입 로그인 창은 닫음), 작품 누름 → 로그인 창 닫기 | 1h 문구 로그인 창, 주소 그대로, 복귀 기록 `/cowatch?create=1`, 보관본 `cowatchTitleId` = 누른 작품 → 기록 없음, 보관본은 남음 | FR-11, SD-21 |
| 89 | 작품 목록을 받지 못하거나 작품이 0개면 작품 칸 없이 흰 상자 하나로 안내한다 | 조건 없음·방 0개, 작품 목록 500 / `items: []` | 띠·작품 칸 없음, 흰 상자 안 「아직 열린 방이 없어요」·설명·「첫 방 만들기」(Figma 1f) / 같음 | FR-4, SD-18 |
| 90 | 조건이 걸린 결과 없음에는 작품 칸이 없다 | 검색어 「없는방」 0개 / 「비번방」 탭 0개 | 검색 결과 없음·조건 결과 없음 화면 그대로(케이스 21), 작품 칸·작품 목록 요청 없음 | FR-4 |
| 91 | 로비 제목 옆에 현재는 넷플릭스만 지원한다는 칩이 보이고, 로비 영역 이름은 「같이보기」만 읽힌다 | 로비 진입(로그인 무관) | 제목 「같이보기」 옆 「현재는 넷플릭스만 지원해요」, 설명 「같은 회차를 보는 사람들과 채팅하며 함께 봐요. PC 크롬에서 쓸 수 있어요.」, 로비 영역 접근 이름 「같이보기」 | FR-4, SD-20 |
| 92 | 조건 없이 방 목록을 끝까지 받았으면 끝 줄 아래에 작품 칸이 붙는다 | 조건 없음, 방 3개·다음 커서 없음, 작품 39개 | 방 카드 3개·끝 줄 아래 구분선과 작품 칸(케이스 81의 머리·12개·「12개 더 보기」), 작품 목록 요청 1회. 「더 보기」·끝 줄·작품 누름은 83·84·87과 같음 | FR-4, SD-22 |
| 93 | 방 목록에 다음 페이지가 남아 있으면 작품 칸을 그리지 않고 작품 목록도 받지 않는다 | 조건 없음, 방 첫 페이지 24개 + `nextCursor` → 끝까지 스크롤 | 작품 칸 없음·작품 목록 요청 0회 → 마지막 페이지 뒤 끝 줄 아래 작품 칸, 요청 1회 | FR-4, SD-22 |
| 94 | 조건이 걸린 방 목록 끝에는 작품 칸이 없다 | 「공개」 탭 / 작품 필터 / 검색어, 방 1개 이상·다음 커서 없음 | 작품 칸 없음, 작품 목록 요청 0회 | FR-4, SD-22 |
| 95 | 방이 있을 때 작품 목록이 실패하거나 0개면 그 자리에 아무것도 그리지 않는다 | 조건 없음, 방 3개·다음 커서 없음, 작품 목록 500 / `items: []` | 방 카드·끝 줄 그대로, 작품 칸·흰 상자·오류 안내 없음 | FR-4, SD-22 |

테스트 층: 1~29·31~36·39·41~43·45~53·55~60·62~95는 페이지 통합(`routes/cowatch.test.tsx`·`routes/index.test.tsx` 배너 케이스 교체, 74~80은 `routes/cowatch-lobby-entry-login.test.tsx`, 81~90·92~95는 `routes/cowatch-title-shelf.test.tsx`, 91은 `routes/cowatch.test.tsx`) — 요청 오리진·파라미터는 `server.use`에서 받은 `request.url`로 본다. `test/setup.ts`에 교차를 발화할 수 있는 `IntersectionObserver` 스텁과 `ResizeObserver` no-op 스텁(observe·unobserve·disconnect)을 더한다 — Astryx `Carousel`이 가드 없이 `ResizeObserver`를 만들어, 없으면 메인 통합 테스트 전체가 메인 오류 화면으로 떨어진다. 14·43은 가짜 타이머·`console.error` 감시, 29·52는 `vi.setSystemTime`으로 30초를 넘긴다. 폭 분기(27·31·35·65·67·68)는 jsdom이 레이아웃과 Tailwind `hidden`을 적용하지 않으므로, 두 배치가 접근 이름 있는 영역으로 모두 렌더되는지와 영역 안(`within`)의 개수·버튼·안내 문구까지만 본다(31·36·47·66도 영역 안에서 고른다). 68은 버튼 활성이 순번 상태로 갈리므로 jsdom에서 본다(스크롤 이동 함수는 스텁). 69~72는 이 PR에서 공용 핸들러와 확장 확인 훅의 호출 인자·횟수(스파이)까지 보고, 「FDH-261 뒤」 기대(입장·넘김·로그인 창·W10b·확인 메시지)는 FDH-261이 핸들러를 채우며 자기 케이스(FDH-261 케이스 93·94)로 검증한다. 71은 md 미만 모양 버튼을 영역 안에서 골라 누른다. 73의 높이 유지(CLS)는 jsdom이 레이아웃을 계산하지 않으므로 폭별 스크린숏으로 본다. 실제 폭 표시(열 수·배치 전환·모바일 탭 줄 「방 만들기」 숨김(61)·한 장 폭 캐러셀 넘김·양옆 띠·스와이프·작품 칸 열 수와 덮개(81))는 375·768·1440 폭에서 Figma와 대조하고 스크린숏을 PR 본문에 남긴다 — E2E는 핵심 여정 하나로 둔다(testing.md §1). 9·23~25는 주소 스키마·응답 스키마·회차 표기 함수 유닛을, 16은 `retry` 함수 유닛을, 55는 `pickAnimeTitle` 유닛을 함께 둔다. 30·37·38은 `lib/api-client.test.ts` 유닛, 39는 `lib/cowatch-launch` `vi.mock`, 40은 워크플로 스텝과 같은 셸 명령을 로컬에서 돌려 PR 본문에 남긴다, 44는 `e2e/cowatch-lobby.spec.ts`(목 기반), 54는 Vitest 유닛과 dev 서버 변환 결과를 확인하는 셸 명령(PR 본문).

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 서버 데이터는 두 쿼리와 작품 목록 쿼리(§3.3)만 원천이다. 주소 쿼리가 조건의 원천이고, 작품 칸에 보이는 작품 수도 컴포넌트 상태이며, 검색 입력 버퍼·작품 후보 표시용 ref·드롭다운 열림과 작품 목록 검색어·감시 요소 교차 여부·400 복구를 마친 키·큰 카드 선택 `roomId`·캐러셀 슬라이드 순번만 컴포넌트 상태다. 스토어·낙관적 업데이트는 없다(ARCH §5.5).
- 로비 목록 상태: 스켈레톤(첫 페이지 대기, 이전 결과 없음 — 0개인데 다음 커서가 있어도 유지) → 목록 | 첫 페이지 오류 | 빈 상태(0개이고 다음 커서 없음, 조건 없음/있음). 목록 안에서 다음 페이지 대기(300ms 뒤 스켈레톤 1행) → 이어 붙임 | 실패 줄 | 400이면 스켈레톤으로 초기화(키당 한 번, 다시 400이면 실패 줄) → … → 끝 줄. 검색어 변경은 목록을 유지한 채 진행 표시 → 새 목록 | 빈 상태.
- 작품 칸 상태(SD-18·SD-19·SD-22): 조건 없음 ∧ (방 0개 ∨ 방 목록 끝) 일 때만 작품 목록을 받는다. 스켈레톤(첫 페이지 대기) → 12개 + 「더 보기」 | 끝 줄(12개 이하) | 방 0개면 흰 상자·방 목록 끝이면 없음(첫 페이지 실패·0개). 「더 보기」 → (다음 페이지가 필요하면 진행 상태 → 늘림 | 실패 줄 → 「다시 시도」) → … → 끝 줄.
- 메인 블록 상태: 스켈레톤(대기) → 보임 | 오류(인라인 오류 → 「다시 시도」 → 스켈레톤) | 없음(0개). 재조회로 0개가 되면 블록이 빠지고, 1개 이상이 되면 다시 보인다. 선택한 방이 재조회 뒤 없으면 1위로 돌아간다. 확장 확인 결과·참여 진행 중 플래그는 FDH-261 훅이 든다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- FDH-227(lobby): 파라미터·커서·`facets` 규칙(lobby §3), 짧거나 빈 페이지에도 커서가 있을 수 있음(lobby §8). FE는 MSW로 먼저 가고 실서버 확인은 227 배포 뒤 dev:live로 한다.
- 계약 4-2·FDH-227: 작품 목록의 가이드 태그는 `facets.animes[].animeId`(이은 우리 가이드 작품 ID, 없으면 null)로 가른다. 계약 4-2와 lobby §3.4 응답 규칙에 이 필드가 있고, 원천은 room-core 작품 hash(room-core §3.4)다. 실서버 확인은 FDH-227 배포 뒤이고 목 핸들러는 먼저 싣는다(§3.8).
- FDH-222(room-core): CORS(`http://localhost:5173`·`https://yris.live`, 자격 증명 없음), 401 `unauthenticated`, cowatch 로컬 포트 8082(room-core §3.6 `server.port`). `.env.example`의 dev:live 예시 주소는 room-core가 정한 값을 인용한다.
- FDH-261(web-join, 이 PR 뒤 머지): `<Outlet />` 아래 방 주소 라우트, `create` 쿼리, §7의 STUB ①~③ 회수(공용 핸들러의 참여·방 만들기 동작 — 메인 블록 「참여하기」·md 미만 카드 포함, 로비·메인 블록 마운트 때 확장 확인, 메인 카드 본문 링크 대상), 생성 뒤 `['cowatch-rooms']` 무효화, 인증 cowatch 요청의 401 경로. 로비 카드에서 여는 동작은 §3.5 버튼 행대로다 — 공개방은 확인 모달 없이 입장 요청을 보내고 결과(3e·활성화 만료·거절)는 방 주소 모달에서 보이며(W10·W10b·W12·로그인 창은 예외), 비번방은 방 주소 모달(3a)로 가며(W11 「이 방으로 입장」도 비번방이면 같은 방 주소 모달로), 방 모달로 가는 이동과 닫기는 로비 조건을 이어 가고 `resetScroll: false`를 준다. 로비에서 연 모달임을 알리는 history state 표시와 그 이름은 261 방 모달 라우트가 정한다. 카드 「참여하기」 접근 이름(「{방제} 참여하기」)을 그대로 쓴다. 261의 라우트·모달·복귀 훅도 `isCowatchEnabled()` 뒤에 두고, 닉네임 null 표시(방장 자리 비움)를 맞춘다. 확장 ID·cowatch 주소는 §3.8 배선을, 목 방은 `mocks/cowatch-rooms.ts`를 쓴다.
- FDH-253: 시청자 수(그전엔 전부 0), 운영 공개 시점과 공개 체크리스트(스위치 켜기·§3.1 걷기 목록).
- FDH-263·공통 인프라: `cowatch.yris.live`가 떠야 스위치를 켤 수 있다.
- B(B-04): 확장 ID 두 개(개발·스토어) — 스위치를 켜는 배포 전에 필요하다.
- FDH-28: `lib/api-client.ts` 가산(§3.3)을 SPEC-FDH-28-auth-fe §3.5에 역반영하도록 보고한다. 진입 로그인 창(§2)은 FDH-28 SD-2가 정하고 `auth-modal-store`의 `cowatchLobby` 맥락과 로그인 복귀 기록을 쓴다.
- FDH-26: `/cowatch` 준비중 페이지·메인 배너의 교체, 메뉴명 변경, 메인 loader 합성 규칙 개정(auth 확정 전 같이보기 블록 선요청 가산 — ARCH-FDH-26 §3 FE·§11 loader 합성 규칙, loader 합성 소유는 FDH-99)을 ARCH-FDH-26·SPEC-FDH-26-cowatch-teaser에 역반영하도록 담당에게 보고한다. core 알림 신청 API 정리는 FDH-26 몫이다.
- 역류 보고 — 장부 SD-16 끝 문장: 장부는 블록 삽입과 배너·알림 폼 걷기를 FDH-26 소관으로 적지만, 블록 삽입은 이 PR(FDH-260)이, 준비중 배너·알림 신청 FE 잔여물 제거는 공개 때 FDH-253 체크리스트가 하고 FDH-26은 문서 역반영만 한다. 사용자 장부라 고치지 않고 한 줄로 보고한다.
- FDH-230(계약 6-1·FDH-230 SD-43): 작품 칸의 작품 목록은 `GET /v1/cowatch/titles`이고 항목의 `coverAssetUrl`(목록용 포스터 절대 URL, nullable)은 cowatch-api가 싣는다. 이 칸이 없는 서버에도 화면은 작품명 자리표시로 돈다(스키마 optional).
- FDH-261(§3.7): 작품 칸 작품 누름은 만들기 입력값 보관본에 작품을 심고 기존 「방 만들기」 길로 연다(`seedCreateDraft`, SD-21).
- B(계약 6-1): 방이 가리키는 작품(`cowatchTitleId`)·이은 우리 작품(`animeId`)·작품명 `{ko, en}`(TMDB 작품명)·커버 키·회차 번호(TMDB 시즌·화)의 원천은 B의 작품 조회다. 서버(room-core·lobby)가 커버 키에 CDN 주소를 붙여 방 요약의 `anime`에 싣고, FE는 목 데이터로 먼저 간다. 가이드 여부 칸은 계약에 없어 카드의 「가이드 없음」은 `anime.animeId` null로 가른다.
- FDH-263: cowatch의 에셋 주소는 2단계가 주입해 cowatch 첫 기동부터 실값이다. 스위치에 따로 걸리는 순서 조건은 없다.
- 역류 보고 — Figma 수정 필요: ① 작품 목록(1b)에 목록 안 검색 결과가 없는 상태가 없어 SPEC이 「찾는 작품이 없어요」를 정했다. ② 방 카드 컴포넌트(3364:2016)의 「가이드 없음」 레이어가 숨김이라 자리를 SPEC이 회차 줄 끝으로 정했다 — 인스턴스에 보이는 예를 하나 둔다. ③ 섹션 7(7a~7c) 헤더 메뉴명이 「같이보기 목록」이다 — SPEC은 「같이보기」다.
- 역류 보고 — 계측: PRD §5·SD-10의 로비 방문 → 입장 전환율은 ARCH에 수단이 없어 로비 방문 이벤트를 두지 않는다. ARCH §8에 측정 경로를 적거나 항목을 좁혀야 한다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 공개 스위치·주소 상수 — define 상수(모드별 기본값)·`lib/cowatch-launch.ts`·`vite-env.d.ts`  (→ARCH §11)
- [ ] 2. 래퍼 `target`·`cache` 가산과 유닛 테스트, `.env.example`  (→FR-4, FR-11)
- [ ] 3. `schemas/cowatch.ts`·`api/cowatch-rooms.ts`(`retry` 규칙 포함)·`mocks/cowatch-rooms.ts`·MSW 핸들러·`test/setup.ts` 목 리셋  (→FR-4, FR-12)
- [ ] ✅ 체크포인트: 케이스 16의 `retry` 유닛·24·30·37·38 유닛, 54의 Vitest 쪽, 기존 전체 스위트 초록(목 핸들러 추가로 메인 테스트 무회귀)
- [ ] 4. 로비 라우트 — 주소 스키마·loader·검색 입력·탭·작품·정렬·`<Outlet />`  (→FR-4)
- [ ] 5. 목록 — 카드·커버 슬롯·작품명 선택 모듈(`lib/anime-title.ts`)·회차 표기 함수·로비 드롭다운(작품·정렬)·조사(es-hangul `josa.pick`)·무한 스크롤·중복 제거·방 수 줄·스크롤 안내·스켈레톤·오류·빈 상태·포커스·모바일 안내 띠·로비 바탕(흰 면), `IntersectionObserver`·`ResizeObserver` 스텁  (→FR-4, NFR-5)
- [ ] 6. 메인 블록 — loader 미리 요청과 머리 주석·`-CowatchSpotlight.tsx`·스켈레톤·인라인 오류·큰 카드(본문 링크 + 링크 밖 「참여하기」)·순위 행·캐러셀(슬라이드 두 모양)과 이전·다음 버튼·공용 핸들러와 확장 확인 훅 연결·관측 함수  (→FR-12)
- [ ] 7. 문구 표(§3.7) ko·en 번들, `nav.cowatch` 변경  (→FR-4, FR-12)
- [ ] ✅ 체크포인트: 케이스 1~36·39·41~43·45~53·55~60·62~73 통과(블록이 든 메인 스위트는 `ResizeObserver` 스텁에 걸려 있다), 준비중 페이지·배너 테스트를 스위치 꺼짐으로 옮겨 통과
- [ ] 8. `deploy.yml` env·인라인 검증 스텝, E2E 1개  (→FR-4)
- [ ] ✅ 체크포인트: 케이스 40·44·54, 폭별 Figma 대조 스크린숏(27·31·35·61·73), STUB 주석 수 — `grep -rn "STUB(FDH-261)" src` = 3건, `grep -rn "STUB(FDH-252)" src` = 0건

이 PR이 두는 STUB 주석(FDH-261은 ①~③이 0건이 되는지로 확인한다):

| # | 자리 | 주석 키 | 회수조건 |
|---|---|---|---|
| ① | 카드·버튼 동작 공용 핸들러 1곳(로비 카드·메인 블록 「참여하기」·md 미만 메인 카드·방 만들기·첫 방 만들기) | `STUB(FDH-261)` | web-join 머지 |
| ② | 로비·메인 블록 마운트 때 확장 확인 훅 1곳 | `STUB(FDH-261)` | web-join 머지 |
| ③ | 메인 블록 카드 본문 링크 대상 함수 | `STUB(FDH-261)` | `/cowatch/rooms/$roomId` 도착 |

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 시청자순에서 페이지 사이에 위로 올라간 방은 새로고침 전까지 안 보일 수 있다 — 수용(ARCH §6 D-2).
- 스크롤 도중 `total`이 바뀔 수 있다 — 방 수 표시는 마지막 페이지 값을 따른다.
- 오래된 목록을 다시 받을 때 요청 수 = 받아 둔 페이지 수다. 로비는 레이트리밋이 없어(SD-17) 제한하지 않는다.
- 서버가 내준 커서를 서버가 계속 400으로 되돌리는 결함이 있어도 복구는 키당 한 번이라 요청이 돌지 않는다 — 다시 시도 줄에서 멈춘다.
- 요약이 없는 멤버가 앞에 몰리면 짧거나 빈 페이지가 이어질 수 있다 — 감시 요소가 화면 안에 있는 동안 커서를 따라 계속 받는다.
- 스위치를 켠 배포 뒤 cowatch가 멈추면 로비는 첫 페이지 인라인 오류, 메인은 블록 자리의 인라인 오류로 가이드 기능과 격리된다.
- 스켈레톤이 보인 뒤 0개가 오면 블록이 빠지며 아래 이어보기·큐레이션이 위로 당겨진다 — 블록 요청은 로그인 확인·부트스트랩보다 먼저 나가 대개 메인 본문보다 먼저 도착하므로 스켈레톤이 보이는 일 자체가 드물다. 0개를 미리 알 값이 응답 밖에 없어 수용한다. 오류 화면(인라인 오류)의 높이가 블록 높이와 달라 생기는 이동도 실패 때만이라 수용한다.
- `cowatchTitleId`가 후보에 없는 작품이면 결과 0개 화면으로 끝난다(오류 아님).
- 표시 언어의 작품명이 없는 작품은 다른 언어 작품명으로 보인다(영어 화면에 한국어 작품명) — 선택 함수 규칙대로 수용.
