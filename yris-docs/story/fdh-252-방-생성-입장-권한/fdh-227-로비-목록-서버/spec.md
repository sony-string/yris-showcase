# Spec: 같이보기 방 생성·입장·권한 — 로비 목록 서버 (lobby)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-252-lobby |
| 도메인 | BE |
| 목적 | room-core가 쓰는 필터별 정렬 집합·요약 위에 비회원 로비 목록(커서·필터·검색·정렬·작품 후보)과 요약 투영, 30초 대조 작업을 더하는 명세 |
| 작성자 | 김민우 |
| 선행 문서 | PRD-FDH-252 (Approved) · ARCH-FDH-252 (Approved) · SPEC-FDH-252-room-core (Approved) |
| 후행 | CodeGen |
| 상태 | Approved |
| 최종 수정일 | 2026-10-07 |

> 참조: `ARCH §n`·`ARCH §6 D-n` = [architecture.md](../architecture.md) · `FR-n`·`US-n`·`NFR-n` = [prd.md](../prd.md) · `SD-n` = [decision.md](../decision.md) · 「room-core §n」 = [SPEC-FDH-252-room-core](../fdh-222-공개방-기반-서버/spec.md) · 「계약 n-m」 = [같이보기 공통 인터페이스 계약](../../../context/cowatch/interface-contract.html). §4 케이스 표의 `#`는 이 문서 로컬 번호다. 키 이름·점수 공식·생성/종료/복구 스크립트는 room-core §3.4가 정본이고 여기서는 읽는 쪽과 대조 작업만 더한다.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `yris-cowatch-api` 한 PR(room-core 머지 뒤)
  - `GET /v1/visitors/rooms` — 비인증, 한 번에 24개, 커서·필터·검색·정렬, 작품 후보(`facets`), 방장 닉네임 해소
  - 요약 투영 — `HostChanged`·`EpisodeChanged`로 로비 요약의 방장·현재 회차를 정본에 맞춤
  - `LobbyReconciler` — 30초 대조(빠진 방 복구, 끝난 방 청소, 고아 멤버 청소, 방장 복사본 재동기)
- 도메인: BE
- 연결: PRD [FR-4, FR-9, FR-11(비회원 경로), FR-12(API), NFR-3, NFR-5, US-4] / Architecture [§3 Backend(`yris-cowatch-api`), §4.2, §5.1, §5.2, §6 D-2·D-8·D-11, §7, §9, §11] / 장부 [SD-4, SD-9, SD-12, SD-13, SD-16, SD-17]
- 이 슬라이스 밖: 로비 화면·무한 스크롤·메인 블록 화면(FDH-260) · 시청자 수 공급(FDH-253 — room-core `LobbyViewerCount`) · 필터 집합에 넣고 빼기(room-core 생성·종료·복구 스크립트) · 닉네임 해소기 자체(room-core)

## 2. 동작 명세 (Behavior Spec — EARS)

### 목록 (→FR-4, FR-11, US-4-1·4-4·4-5, ARCH §6 D-2)
- WHEN 누구든(인증 없이) `GET /v1/visitors/rooms`를 요청하면, THE SYSTEM SHALL 고른 필터·정렬의 집합에서 커서 다음 24개의 방 요약과 `facets`·`nextCursor`·`total`을 200으로 응답한다. `Authorization` 헤더가 있어도 보지 않는다.
- THE SYSTEM SHALL 닫힘 대기 방(시청자 0)도 목록에 그대로 둔다(SD-4).
- WHEN 커서 뒤 집합 멤버가 24개보다 많으면(요약이 빠진 고아 멤버 포함), THE SYSTEM SHALL 24번째로 훑은 멤버의 집합 점수로 `nextCursor`를 만들고(검색 경로는 §3.4의 검색 페이지 규칙), 아니면 null로 둔다.

### 커서 (→FR-4, ARCH §6 D-2)
- THE SYSTEM SHALL 커서를 점수와 조건 요약을 담은 불투명 문자열로 만든다(§3.2).
- IF 커서를 풀 수 없거나 조건 요약이 지금 요청의 조건과 다르면, THEN THE SYSTEM SHALL 400 `invalid-request`로 응답한다.
- WHEN 커서가 목록 끝을 넘으면, THE SYSTEM SHALL `items: []`·`nextCursor: null`로 200 응답한다(커서에 만료는 없다).

### 필터·정렬·검색 (→FR-4, US-4-2·4-3·4-4)
- WHEN `sort`가 없으면 `viewer_count_desc`로, `visibility`·`cowatchTitleId`가 없으면 전체로 본다.
- IF 파라미터에 값이 있는데 허용값이 아니면(`sort=popular`·`visibility=public` 소문자·`cowatchTitleId=abc`·`0`), THEN THE SYSTEM SHALL 400 `invalid-request`로 응답한다.
- WHEN 형식이 맞는 `cowatchTitleId`에 열린 방이 없으면(같이보기 작품 목록에 없는 ID 포함), THE SYSTEM SHALL 200 `items: []`·`total: 0`으로 응답한다.
- WHEN `title`이 있으면, THE SYSTEM SHALL §3.3 정규화로 방제 또는 TMDB 작품명(`ko`·`en` 어느 쪽이든)에 포함된 방만 고르고 필터와 동시에 적용한다. 정규화 뒤 빈 값이면 길이 검사 없이 검색하지 않은 것으로 본다.
- IF `title`이 정규화 뒤(공백 제거 전) 코드 포인트 50자를 넘으면, THEN THE SYSTEM SHALL 400 `invalid-request`로 응답한다.

### 작품 후보·방장·캐시 (→FR-4, FR-9, US-4-2)
- THE SYSTEM SHALL `facets.animes`를 방 종류·작품·검색어와 무관한 LIVE 전체 기준으로 싣는다(§3.4).
- THE SYSTEM SHALL `facets.animes` 항목마다 그 작품에 이은 우리 가이드 작품 `animeId`(없으면 null)를 싣는다. 값은 방 생성·복구 때 작품 hash에 저장한 `SupportedTitle.animeId`다(§3.4).
- WHEN 응답을 조립하면, THE SYSTEM SHALL 그 페이지 방장만 room-core 닉네임 해소기로 한 번 해소하고, 실패하면 `host.nickname`·`nicknameCode`를 null로 두고 200으로 응답한다.
- THE SYSTEM SHALL 200 응답에 `Cache-Control: max-age=30, public`, 오류 응답에 `no-store`를 붙인다.

### 요약 투영 (→FR-4, ARCH §5.2, ARCH §6 D-2)
- WHEN `HostChanged`·`EpisodeChanged`를 받으면, THE SYSTEM SHALL 사건 값을 쓰지 않고 정본에서 다시 읽어 로비 요약을 고친다 — 방장은 방 상태 hash, 회차는 `SyncStateProvider.current`. 요약이 없는 방, 방 상태 hash가 없는 방(방장), 동기화 상태가 비어 있는 방(회차)이면 아무것도 쓰지 않는다.

### 대조 작업 (→FR-4, ARCH §6 D-8·D-11, ARCH §7)
- WHEN 30초마다, THE SYSTEM SHALL 잠금을 잡은 인스턴스 하나에서 요약을 먼저 읽고 RDS를 뒤에 읽어 §3.6 순서로 대조한다: 빠진 방 복구(생성 10초 안 된 방 제외) → 끝난 방 청소 → RDS에 없는 방 청소 → 고아 멤버 청소 → 방장 복사본 재동기.
- THE SYSTEM SHALL 요약을 읽은 뒤 RDS에서 LIVE로 보이는 방은 어떤 단계에서도 지우지 않는다.
- WHEN 끝난 지 1분 지난 방의 요약이 남아 있으면, THE SYSTEM SHALL `RoomLifecycle.end(방, RDS의 종료 사유)`를 다시 불러 키를 지우고 `RoomEnded`를 다시 낸다.

### 반출 금지 (→SD-9)
- THE SYSTEM SHALL 검색어·필터 값을 앱 로그·DB·지표 태그 어디에도 싣지 않고, 검색·필터 사용 여부가 드러나는 지표(검색 요청 때만 기록되는 지표 포함)도 두지 않는다. 요청 URL이 APM 추적에 남는 것은 수용한다(SD-9). 형식이 틀린 파라미터의 400(타입 불일치·깨진 인코딩)에서 트레이서가 예외 메시지·스택 태그에 같은 값을 싣는 것도 같은 범위로 수용한다 — 그 값은 같은 스팬의 URL 태그에 이미 있다.

## 3. 인터페이스 상세 (Interface Detail)

### 3.1 요청 (계약 4-2 보강)

| 파라미터 | 규칙 |
|---|---|
| `sort` | `viewer_count_desc`(기본)·`viewer_count_asc`·`created_at_desc` |
| `visibility` | `PUBLIC`·`PRIVATE`(스냅샷 enum과 같은 대문자). 없으면 전체. 웹은 URL의 소문자를 대문자로 바꿔 보낸다 |
| `cowatchTitleId` | 같이보기 작품 ID(계약 1-1), 1 이상 정수. 없으면 전체 |
| `title` | §3.3. 없거나 정규화 뒤 빈 값이면 검색 없음 |
| `cursor` | §3.2. 없으면 첫 페이지 |

요청 record는 `room.dto.api.external.request`에 두고 `@ModelAttribute`로 바인딩한다(core `/v1/visitors/*` 선례). 필드: `String sort`(`@Pattern` 세 값 또는 빈 문자열 — 서비스가 enum으로 바꾼다), `Visibility visibility`(Spring 기본 변환 — 대소문자 정확 일치), `@Positive Long cowatchTitleId`, `String title`, `String cursor`. 값이 빈 파라미터(`sort=`·`visibility=`·`cowatchTitleId=`·`title=`·`cursor=`)는 없는 것으로 본다 — `visibility`·`cowatchTitleId`는 Spring 기본 변환이 빈 문자열을 null로 두고, 나머지는 서비스가 blank를 null로 바꾼다. 대소문자를 무시하는 전역 변환기는 등록하지 않는다(`visibility=public`은 400이어야 한다). 형식 오류는 room-core `common.exception`을 거쳐 400 `invalid-request`로 나간다. 모르는 추가 파라미터는 무시한다. 컨트롤러는 `@AuthenticatedUser`를 선언하지 않는다(room-core 필터는 401을 던지지 않는다).

집합 선택: `visibility`·`cowatchTitleId` 조합으로 room-core의 scope(`all`·`public`·`private`·`anime:{cowatchTitleId}`·`anime:{cowatchTitleId}:{visibility}`)를, `sort`로 `viewers:`/`created:` 집합을 고른다. 방향은 `viewer_count_desc`·`created_at_desc`가 내림차순, `viewer_count_asc`가 오름차순이다. 점수에 일련번호가 섞여 있어(room-core §3.4) 같은 시청자 수끼리는 시청자 많은 순에서 나중에 생긴 방이 앞, 적은 순에서 먼저 생긴 방이 앞이다.

### 3.2 커서

`base64url(JSON {"s": <점수 long>, "q": "<조건 요약 8자>"})`, 패딩 없음.

- `q` = SHA-256(`"c1|" + sort + "|" + visibility + "|" + cowatchTitleId + "|" + 정규화 검색어`)의 16진 앞 8자. 해시 입력은 기본값을 적용한 뒤의 값이다 — `sort`는 API 소문자 값(생략이면 `viewer_count_desc`), `visibility`는 enum 이름 또는 빈 문자열, `cowatchTitleId`는 10진수 또는 빈 문자열, 검색어는 §3.3 정규화(공백 제거까지) 또는 빈 문자열. 그래서 같은 조건을 다른 표면으로 보내도(`sort` 생략↔명시, 「진격의 거인」↔「진격의거인」, 공백만↔`title` 없음) 커서가 이어진다. 앞머리 `c1`은 커서 형식 표시다 — 커서 모양을 바꾸면 `c2`로 올려 옛 커서를 조건 불일치(400)로 돌려보낸다.
- 요청: 풀기 실패·JSON 형식 오류·`s`가 정수가 아니거나 없음·`q`가 16진 8자가 아님·`q` 불일치 → 400. 커서 JSON은 트리(`JsonNode`)로 읽어 `s`는 long 범위의 정수 숫자 노드, `q`는 문자열 노드만 받는다 — record로 바로 읽으면 Jackson 기본 설정이 `"123"`·`1.5`를 숫자로 바꿔 받아 버린다. 통과하면 `s`를 배타 경계로 그 다음부터 꺼낸다.
- 검색어 원문을 커서에 담지 않는다(요약값만).

### 3.3 검색 정규화 (SD-9 반출 금지)

양쪽(검색어, 방제·TMDB 작품명 `ko`·`en`)에 같은 규칙: 앞뒤 공백 걷기 → NFC → `toLowerCase(Locale.ROOT)` → 모든 공백 제거 → 부분 문자열 포함. 공백 판정은 어디서나 `Character.isWhitespace(c) || Character.isSpaceChar(c)`(NBSP·전각 공백 포함)이고, 앞뒤 걷기도 이 판정을 쓰는 헬퍼로 한다(`String.strip()`은 NBSP를 걷지 못한다). 정규화 뒤 빈 값이면 길이 검사 없이 검색 없음이다. 길이 검사는 앞뒤 걷기·NFC 뒤, 공백 제거 전의 코드 포인트 수로 한다(웹과 같은 기준). 작품명은 `ko`·`en`을 따로 비교해 어느 하나라도 포함하면 일치이고, null인 언어는 빼며 둘 다 null이면 방제만 비교한다. 순서는 core `EmailNormalizer`(trim → NFC → 소문자)를 따르되, 앞뒤 걷기만 위 헬퍼로 바꾼다.

### 3.4 응답

`{items:[방 요약], facets:{animes:[{cowatchTitleId, animeId, title{ko, en}, roomCount}]}, nextCursor, total}`.

| 필드 | 원천 |
|---|---|
| 방 요약 | 필드는 `roomId`·`title`·`status`(`LIVE`)·`visibility`·`anime{cowatchTitleId, animeId, title{ko, en}, coverAssetUrl, bannerAssetUrl}`·`episodeRange{start, end}`·`nowEpisode`·`host{userId, nickname, nicknameCode}`·`viewerCount`·`createdAt`·`endedAt`(null)뿐이다. 요약 JSON은 타입 있는 record로 읽고 응답은 이 필드만 담은 DTO로 조립한다 — 저장용 `hostId`는 `host.userId`로만 낸다. 닉네임 해소 실패면 `host.nickname`·`nicknameCode`가 null. `viewerCount` = `viewers:all` 점수 ÷ 10^7 몫(없으면 0). `anime.cowatchTitleId`는 방이 가리키는 같이보기 작품, `anime.animeId`는 그 작품에 이은 우리 가이드 작품 ID(없으면 null)다. 회차(`episodeRange.start`·`end`·`nowEpisode`)는 `EpisodeRef` `{cowatchEpisodeId, season, episode}`(번호는 TMDB 시즌·화)이고 그 밖의 회차 정보(동기화 위치·OTT 등)를 싣지 않는다(NFR-5). 비번방도 같은 필드를 싣는다(코드·해시는 요약에 없다). 이은 `animeId`와 TMDB 작품명(`{ko, en}`, 빈 언어는 null 그대로)은 요약에 저장된 값을 그대로 내고, 목록용 포스터는 요약의 `coverAssetKey`에 room-core `AssetUrlFactory`로 주소를 붙인 `coverAssetUrl`(키가 null이면 null)로, 배너는 `bannerAssetKey`(없으면 `coverAssetKey`)로 같은 규칙의 `bannerAssetUrl`(둘 다 null이면 null)로 낸다 — 대체 규칙은 room-core 스냅샷 조립과 같은 한 곳을 쓴다(SPEC-222 §3.3) — 생성 때 쓴 요약은 작품이 나중에 지원 목록에서 빠져도 그 값을 유지하지만(단건 스냅샷은 null), 복구로 다시 만든 요약은 그 시점 작품 목록을 따르므로 빠진 작품이면 `anime.animeId`·`anime.title`의 `ko`·`en`·`coverAssetUrl`·`bannerAssetUrl`이 null이고 회차는 `cowatchEpisodeId`만 채운다(room-core 복구 규칙). 웹은 null을 처리한다(§6·§7) |
| `facets.animes` | 작품 집계 두 hash(`anime-count`·`anime-title`, 필드는 `cowatchTitleId`). `anime-title` 값은 작품 JSON `{animeId, title{ko, en}}`(room-core §3.4)이고 `animeId`·`title`을 그대로 옮긴다. `animeId`는 이은 우리 가이드 작품 ID이고 없으면 null이다 — 원천은 방 생성(`room-create`)·복구(`room-restore`)·요약 복원(`lobby-summary-restore`, §3.5) 때 `CatalogClient.findSupportedTitle`로 받은 `SupportedTitle.animeId`이고, 세 경로 모두 요약 `anime.animeId`와 같은 값을 쓴다. 같은 작품의 방이 여럿이면 가장 나중에 쓴 값이 남는다. `title`은 `{ko, en}`(빈 언어는 null 그대로). 방 수 0 이하이거나 작품명이 없거나 두 언어가 모두 null인 항목은 뺀다. `roomCount` 내림차순, 같으면 `cowatchTitleId` 오름차순, 개수 제한 없음, 모든 페이지에 싣는다 |
| `nextCursor` | 비검색 — 25번째 멤버가 있을 때 24번째로 훑은 멤버의 집합 점수(고아 멤버도 훑은 수에 든다). 검색 — 아래 검색 페이지 규칙 |
| `total` | 응답 시점에 필터·검색을 모두 적용한 방 수. 검색이 없으면 고른 집합의 `ZCARD`(고아 멤버 포함 — 대조가 30초 안에 치운다), 검색이면 커서와 무관한 전체 일치 수. 페이지마다 다시 센다 |

검색 페이지 규칙: `lobby-scan` 결과를 §3.3 일치로 거른다 → 커서 점수 뒤(방향대로 배타)만 남긴다 → 앞 24개 → 25번째 일치가 있을 때만 24번째 일치의 집합 점수로 `nextCursor`.

메인 블록(FR-12·SD-16)은 새 API 없이 `visibility=PUBLIC&sort=viewer_count_desc` 첫 응답의 앞 5개다.

### 3.5 스크립트 (room-core §3.4 가산)

| 스크립트 | 동작 |
|---|---|
| `lobby-page` | 키: 고른 집합·요약 hash·`viewers:all`. 인자: 커서 점수(없으면 끝값)·방향. 커서 점수 다음(배타 `(s`) 25개를 방향대로 `ZRANGE BYSCORE [REV] LIMIT 0 25 WITHSCORES` → 그 멤버의 요약 `HMGET`·`viewers:all` `ZMSCORE` → 집합 `ZCARD`. 반환 `[[멤버, 집합 점수, 요약 JSON 또는 nil, 시청자 점수 또는 nil]…, ZCARD]`. 점수는 정수 문자열로 받아 long으로 바꾼다. 한 번에 돌려 방 종료와 겹쳐도 한 시점의 결과다 |
| `lobby-scan` | 검색용 — 고른 집합 전체(≤300)를 정렬 순서로. 반환은 `lobby-page`와 같은 항목 모양(ZCARD 없음) |
| `lobby-summary-patch` | 방장: 요약이 있고 방 상태 hash가 있을 때만 요약의 `hostId`를 **스크립트 안에서 읽은** `info.hostId`로 바꾼다(서비스가 읽은 값을 넘기면 역순 덮어쓰기가 되살아난다). 회차: 요약이 있을 때만 인자로 받은 `nowEpisode`(서비스가 `SyncStateProvider.current`로 막 읽은 값 — 비었으면 부르지 않는다)로 바꾼다 |
| `lobby-summary-restore` | 방 상태 hash는 있는데 요약이 없는 방. 키: `info`·요약 hash·여덟 집합·`viewers:all`·`anime-count`·`anime-title`. 인자: 요약 JSON(서비스가 방 상태·`CatalogClient`·`SyncStateProvider`로 만든 것 — 이은 `animeId`·작품명 `{ko, en}`·목록용·배너용 포스터 키 포함, 동기화 상태가 없으면 시작 회차, room-core 복구 규칙)·`cowatchTitleId`·작품 JSON `{animeId, title{ko, en}}`(요약 `anime`의 `animeId`·`title`과 같은 값 — `anime-title`에 쓴다). 첫 줄에서 `info`가 없으면 `ABSENT`로 끝낸다. 요약 `HSETNX`가 성공했을 때만 여덟 집합 `ZADD NX`와 작품 집계를 올린다 — 점수는 room-core §3.4 공식을 스크립트 안에서 `info`의 `createdAt`(epoch ms 정수)·`lobbySeq`로 계산한다(시청자 점수는 `viewers:all`에 있으면 그 값, 없으면 시청자 0 = `lobbySeq` mod 10^7). 점수는 Lua 숫자 그대로 `ZADD`에 넘긴다 — 문자열로 이어 붙이면 1.7e15대 정수가 `%.14g`로 잘린다. 반환 `RESTORED`·`EXISTS`·`ABSENT`. 방 상태 hash를 통째로 복사하지 않는다(비밀번호 해시가 섞이지 않게 — FDH-224) |
| `lobby-orphan-sweep` | 집합 키 하나 — 요약이 없는 멤버만 `ZREM`(확인과 삭제를 한 번에 해 방금 생긴 방을 지우지 않는다). 반환은 지운 멤버 목록 |

### 3.6 대조 작업 `LobbyReconciler` (ARCH §3·§6 D-8·D-11)

- 잠금 `cowatch:room:lobby:reconcile-lock`(소유 토큰, TTL = 대조 주기 30초). 성공한 회차는 잠금을 풀지 않고 TTL로 흘려보낸다 — 인스턴스마다 30초 주기가 따로 돌므로, 끝나자마자 풀면 N대면 30초에 N번 대조한다(약 31대면 초당 한 번). 실패한 회차만 room-core `lock-release`로 풀어 다음 인스턴스가 곧바로 이어받게 한다. 대조기가 가진 전용 단일 스레드(빈 아님, `SmartLifecycle`로 켜고 끄며 재시작 가능)에서 30초 고정 지연, 첫 실행은 약 5초 뒤 — 기동 직후 첫 실행이 대체 구현 기동·Redis 비움 뒤 로비를 빨리 채운다. `@Scheduled` 공용 스케줄러에 두지 않는다 — 253이 `@EnableWebSocketMessageBroker`를 켜면 `@Scheduled`가 스프링 STOMP의 `MessageBroker-` 스케줄러로 가서 주기 작업이 한 스케줄러에 섞이고, DB·Redis 장애 때 대조가 다른 주기 작업을 밀어낸다(room-core 기록 반영과 같은 이유). 풀 배치는 ARCH-FDH-253 §3 「서버 스레드 구성 — 벌크헤드」 표.
- 읽기 순서: ① 요약 hash의 방 ID 전체 → ② RDS의 LIVE 방(`room_uid`·`created_at`, 부분 인덱스 `idx_room_live`) → ③ ①에 있고 ②에 없는 ID만 `SELECT room_uid, status, ended_at, end_reason, cowatch_title_id, visibility FROM room WHERE room_uid IN (…)`(`uk_room_room_uid`, `JdbcClient` — room-core §5 선례)로 다시 읽는다. ③에서 LIVE면(그 사이 생겼거나 복구됨) 건너뛰고, `ENDED`면 2단계, 행이 없으면 3단계로 보낸다. 요약을 읽은 뒤 RDS에서 LIVE로 보이는 방은 절대 지우지 않는다.
- 순서
  1. **빠진 방 복구** — ②에서 생성 10초가 지난(`created_at < now − 10초`) 방 중 ①에 없는 방을 `RoomRestorer`로 복구한다(room-core의 RESTORED 뒤 RDS 재확인을 그대로 탄다 — 그 사이 끝난 방은 되살아나지 않는다). 10초는 생성 요청의 커밋과 생성 스크립트 사이에 끼어들지 않으려는 유예다. `RoomRestorer`가 스크립트 결과(`RESTORED`·`SKIPPED`)를 돌려주고 복구 계기(`trigger`)를 받도록 이 PR이 room-core를 넓힌다. `SKIPPED`면 `lobby-summary-restore`를 부르고, `RESTORED`일 때만 ERROR(요약만 빠졌던 이상 상태), `EXISTS`·`ABSENT`는 DEBUG(다른 경로가 먼저 복구했거나 방이 끝남)를 남긴다.
  2. **끝난 방 청소** — ③에서 `ENDED`이고 종료 1분이 지난 방은 `RoomLifecycle.end(방, RDS end_reason)`를 다시 부른다(키 삭제 + `RoomEnded` 재발행, room-core가 멱등으로 보장). 종료 1분 안이면 진행 중인 종료와 겹치지 않게 둔다.
  3. **RDS에 없는 방** — ③에서 행이 없는 방 ID(대체 구현 reset·수동 삭제)는 요약의 작품·공개 여부로 키를 정해 room-core `room-end` 스크립트로 지운다. 사건은 내지 않는다.
  4. **고아 멤버** — `SCAN MATCH cowatch:room:lobby:viewers:*`·`created:*`로 집합 키를 모아 키마다 `lobby-orphan-sweep`. 돌려받은 멤버를 합쳐 서로 다른 방 ID 수를 센다.
  5. **방장 재동기** — 요약이 있는 방마다(≤300) `lobby-summary-patch`(방장)를 파이프라인으로 부른다. 투영 이벤트를 놓쳤어도 30초 안에 맞춰진다(방장 방 수 상한은 요약이 아니라 RDS로 센다 — room-core §3.4).
- 실패하면 ERROR를 남기고 다음 주기에 다시 한다. 회차가 30초를 넘겨 잠금이 만료돼 대조가 겹쳐도 모든 단계가 스크립트 조건과 `end` 멱등으로 안전하다(`RoomEnded` 재발행만 겹칠 수 있다) — 잠금 연장 장치는 두지 않는다. 방 하나·단계 하나의 예외는 그 방·단계만 ERROR로 남기고 나머지 방·단계는 계속한다(B 조회가 계속 실패해도 청소·재동기가 멈추지 않게). 테스트는 스케줄을 끄고 직접 호출한다.
- 대체 구현: 고정 방 행(R1·R3, FDH-224의 R2)의 `created_at`은 기동(리셋이면 리셋) 2시간 전이다(room-core·224 기동 SQL — 첫 대조의 10초 유예에 걸리지 않게).

### 3.7 요약 투영 리스너

`RoomProjectionListener`(ARCH §3) — `HostChanged`·`EpisodeChanged`를 리스너가 가진 빈 아닌 실행기(스레드 1, 대기열 1,000, 거절 시 WARN — 실행기 빈을 두면 Boot 기본 작업 실행기가 물러난다)에 넘겨 `lobby-summary-patch`를 부른다. 한 스레드가 차례로 처리해 회차는 매번 최신 `current`를 읽는다. 실패는 WARN(대조 작업이 방장을 다시 맞춘다. 회차는 다음 `EpisodeChanged`까지 기다린다 — §8).

### 3.8 설정·배치·관측

| 키·위치 | 값 |
|---|---|
| `yris.lobby.*` | 페이지 24 · `Cache-Control` 30초 · 대조 주기 30초 · 잠금 TTL 30초(대조 주기와 같게) · 신규 방 유예 10초 · 끝난 방 청소 1분 · 대조 on/off |
| `room.controller.external.VisitorRoomController` | `GET /v1/visitors/rooms`, 인증 인자 없음 |
| `room.service.LobbyService`·`LobbyReconciler`·`RoomProjectionListener` | §3.2~§3.7 |
| `room.repository.RoomRedisRepository` | §3.5 스크립트 |

- 대조 한 번마다 INFO 한 줄(복구·청소 수, 걸린 시간). 지표 `yris.lobby.reconcile.cleaned{kind}`(`ended`·`missing-row`·`orphan`) — 단위는 모두 방이다(대조 한 번에 청소된 서로 다른 방 ID 수, 고아가 여러 집합에 있어도 방 하나). 복구는 room-core `yris.room.restored{trigger=reconciler}`. 열린 방 수 게이지 `yris.lobby.live.rooms`(대조 때 `viewers:all` ZCARD, 태그 없음) — 검색이 훑는 방 수는 이 값을 넘지 않으므로 검색 비용 감시도 이것으로 한다. 요청 지연은 Micrometer 기본 `http.server.requests`.
- `Cache-Control`: 200은 컨트롤러가 `ResponseEntity.ok().cacheControl(CacheControl.maxAge(30초).cachePublic())`로, `no-store`는 room-core `common.exception` 처리기가 만드는 모든 오류 응답(도메인 예외·프레임워크 400·5xx 포괄 처리기)에 싣는다. 필터로 미리 거는 방식은 헤더가 겹칠 수 있어 쓰지 않는다.
- 검색어·필터 값은 앱 로그·지표 태그에 없다(§2). 요청 URL(쿼리 문자열 포함)은 APM 추적에 남는다 — 모든 요청 공통이라 수용한다(SD-9).
- CORS는 room-core 설정(웹 origin, GET, 자격 증명 없음). 레이트리밋 없음(NFR-3·SD-17).

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | 비회원 첫 페이지 | 인증 없이, 파라미터 없음 | 200, 시청자 많은 순, 항목에 제목·작품·회차 범위·`nowEpisode`·`host`(닉네임)·`viewerCount`·`visibility`·`status` LIVE·`endedAt` null | FR-4, FR-11, US-4-1 |
| 2 | 무효 인증 헤더 | 만료·틀린 `Authorization` | 200 | FR-11 |
| 3 | 페이지 넘김 | 최신순, LIVE 30개 | 첫 페이지 24개·`nextCursor`, 둘째 페이지 6개·`nextCursor` null, 두 페이지 겹침 없음 | FR-4 |
| 3a | 시청자순 페이지 넘김 | 시청자 수 0~29가 서로 다른 30개 방, `viewer_count_asc`·`viewer_count_desc` 각각 두 페이지 | 순서가 정확히 오름·내림, 24개/6개, 겹침 없음, 둘째 `nextCursor` null | FR-4, US-4-4 |
| 4 | 경계 | 24개 / 23개 / 0개 | `nextCursor` null / null / `items: []`·`total: 0` | FR-4 |
| 5 | 끝을 넘은 커서 | 마지막 방 점수보다 뒤인 커서 | 200 `items: []`·`nextCursor` null | FR-4 |
| 6 | 최신순 안정 | 첫 페이지 뒤 새 방 생성, 둘째 페이지 | 중복·누락 없음(새 방은 첫 페이지 위쪽) | FR-4, ARCH §6 D-2 |
| 7 | 시청자순 순위 변동 | 첫 페이지 뒤 ① 둘째 페이지 대상 방 X의 점수를 커서 위로 올림 ② 첫 페이지 방 Y를 커서 아래로 내림 | 둘째 응답에 X 없음 / Y 포함(겹침 — 웹이 `roomId`로 거른다) | FR-4 |
| 8 | 동률 순서 | 시청자 수가 같은 두 방 — 많은 순 / 적은 순 | 나중에 생긴 방이 앞 / 먼저 생긴 방이 앞 | FR-4, US-4-4 |
| 9 | 방 종류 | `visibility=PUBLIC` / `PRIVATE` / 생략 | 해당 집합만 / 해당 집합만 / 전체 | FR-4 |
| 10 | 작품 + 방 종류 | 30개 중 A1 12개(비번방 섞임), `cowatchTitleId=17&visibility=PUBLIC`(A1) | A1 공개방만, `facets`는 LIVE 전체 기준 작품별 방 수 | FR-4, US-4-2 |
| 11 | 작품 후보 | 방 종류 탭·검색어·둘째 페이지·`cowatchTitleId` 필터를 바꿔도 | `facets` 동일, 항목 키는 `cowatchTitleId`·`animeId`·`title`·`roomCount`(A1 17·A2 23), `roomCount` 내림차순·같으면 `cowatchTitleId` 오름차순, 방 없는 작품 없음, 항목 `title`은 `{ko, en}`(A2는 `en` null) | FR-4 |
| 12 | 검색 | `title=정주행` + 작품 필터 | 방제나 작품명에 든 방만, 필터와 동시 적용, `total` = 일치 수 | FR-4, US-4-3 |
| 12a | 두 언어 작품명 검색 | 방제에 검색어가 없는 방들 — `title=attackon`(A1 `en` 「Attack on Titan」) / `title=진격`(A1 `ko`) / A2(`en` null) 방에 영어 검색어 | A1 방 일치 / A1 방 일치 / A2 방은 `ko`로만 대조, 오류 없음 | FR-4, US-4-3 |
| 13 | 정규화 | 「진격의거인」 / 「ABC」→「abc 방」 / NFD 한글 검색어 / NFD로 저장된 방제 / U+3000·U+00A0이 낀 검색어 / 작품명 두 언어가 모두 null인 방 | 띄어쓰기 달라도 일치 / 대소문자 무시 / NFC와 같게 일치 / 일치 / 공백 없는 것과 같게 일치 / 방제로만 대조, 오류 없음 | FR-4 |
| 14 | 검색어 경계 | 공백만 / NBSP만 51자 / 코드 포인트 50자 / 51자 / 가운데 공백 포함 51자(공백 빼면 45자) / 앞뒤 공백 포함 55자(걷은 뒤 50자) / 앞뒤 NBSP 포함 52자(걷은 뒤 50자) / NFD 60자(NFC 50자) | 검색 없음과 같은 결과 / 검색 없음과 같은 결과 / 200 / 400 `invalid-request` / 400 / 200 / 200 / 200 | FR-4 |
| 15 | 검색 페이지 | 일치 30개(불일치 방 섞임), 커서로 둘째 페이지 — `viewer_count_desc` / `created_at_desc` | 둘 다 일치 결과만 24개·6개로 이어짐, 겹침 없음, 첫 `nextCursor.s` = 24번째 일치 방의 집합 점수, `total` 두 페이지 모두 30 | FR-4 |
| 16 | 기본값·모르는 값 | `sort` 생략 / `sort=popular` / `visibility=public` / `cowatchTitleId=abc` / `cowatchTitleId=0` / `sort=`·`visibility=`·`cowatchTitleId=`·`title=`·`cursor=` | 시청자 많은 순 / 400 / 400 / 400 / 400 `invalid-request` / 파라미터 없음과 같은 200 | FR-4 |
| 17 | 방 없는 작품 | 형식 맞는, 열린 방 없는 `cowatchTitleId` / 같이보기 작품 목록에 없는 `cowatchTitleId`(예: 999) | 둘 다 200 `items: []`·`total: 0` | FR-4 |
| 18 | 커서 형식 | base64가 아님 / JSON 아님 / `q` 없음 / `s` 없음 / `s`가 숫자 같은 문자열 `"123"` / `s`가 소수 `1.5` / `q`가 7자 | 400 `invalid-request` | FR-4, ARCH §6 D-2 |
| 18a | 커서 내용 | 검색어가 있는 요청의 `nextCursor`를 풀어 봄 | 키는 `s`·`q` 둘뿐, 검색어 원문 없음 | FR-4, SD-9 |
| 19 | 조건이 바뀐 커서 | 시청자순 커서를 최신순에 / A1 커서를 A2에 / 검색어를 바꿔서 | 셋 다 400 `invalid-request` | FR-4 |
| 19a | 같은 조건 다른 표면 | `sort` 생략 커서를 `sort=viewer_count_desc`에 / 「진격의 거인」 커서를 「진격의거인」에 / 공백만인 `title` 커서를 `title` 없이 | 셋 다 200, 이어짐 | FR-4 |
| 20 | 메인 블록 | `visibility=PUBLIC&sort=viewer_count_desc` / 공개방 0개(비번방만) | 비번방 없음·앞 5개 시청자 많은 순 / `items: []` | FR-12, SD-16 |
| 21 | 닫힘 대기 방 | 시청자 0인 방 | 목록에 그대로 | FR-4, SD-4 |
| 22 | 항목 필드 | 비번방 포함 목록 | 모든 항목의 키 집합이 §3.4 필드와 정확히 같음(최상위 `hostId` 없음, `anime` 키는 `cowatchTitleId`·`animeId`·`title`·`coverAssetUrl`·`bannerAssetUrl`(저장용 `coverAssetKey`·`bannerAssetKey` 없음, 커버가 있는 방은 `https://asset.test/`로 시작, A1 방은 `cowatchTitleId` 17·`animeId` 9, A2 방은 23·null), `anime.title` 키는 `ko`·`en`), 비번방도 같은 필드, 코드·해시 없음 | FR-4, US-3-5 |
| 22a | 회차 필드 | `EpisodeChanged` 투영 뒤 항목 | `nowEpisode`·`episodeRange.start`·`end`의 키는 `cowatchEpisodeId`·`season`·`episode`뿐(A1 방은 `season` 2·`cowatchEpisodeId` 4127~4138 안), `sync`·`ott`·`positionMs`·`hostVersion`·`me`·`subscribe` 키 없음 | NFR-5 |
| 23 | 시청자 수 | `LobbyViewerCount.update(R, 3)` 뒤 / 253 전 | `viewerCount` 3 / 0 | FR-4 |
| 24 | 방장 닉네임 | 서로 다른 방장 24명 페이지 / 10분 안 재요청 / 방장 U1이 방 3개(위임 포함) | core 호출 1회(캐시에 없는 것만) / 0회 / `ids`에 U1 한 번 | FR-9 |
| 25 | core 장애 | 해소기 시간 초과 | 닉네임·코드 null, 200 | FR-9 |
| 26 | 고아 멤버 | 멤버 25개 중 3·10번째가 요약 없는 고아 | `items` 22개, `nextCursor.s` = 24번째 멤버의 점수, `total`은 ZCARD 그대로 | FR-4 |
| 27 | 캐시 헤더 | 200 / 400 / Redis 장애 5xx | `Cache-Control: max-age=30, public` / `no-store` / `no-store` | FR-4, ARCH §6 D-2 |
| 28 | 방장 투영 | `changeHost` 뒤 `HostChanged` / 옛 `HostChanged`가 늦게 도착 | 요약 방장 = 새 방장 / 되돌아가지 않음(정본 재읽기) | FR-4 |
| 29 | 회차 투영 | `EpisodeChanged` 뒤 / 요약 없는 방의 사건 / `current`가 빈 방의 사건 | `nowEpisode` = 동기화 상태의 현재 회차 / 쓰기 없음 / `nowEpisode` 그대로 | FR-4 |
| 29a | 투영 순서 | `EpisodeChanged` 두 건을 연달아 발행 | 최종 `nowEpisode` = 나중 회차(한 스레드가 차례로 처리) | FR-4 |
| 29b | 방 상태 없는 방장 투영 | 방 상태 hash가 없는 방의 `HostChanged` | 쓰기 없음 | FR-4 |
| 30 | 방장 재동기 | 요약 `hostId` = U1, 방 상태 hash 방장 = U2인 방, 대조 1회 | 요약 `hostId` = U2 | FR-4 |
| 31 | Redis 비움 뒤 복구 | Redis 비운 뒤 대조 1회 | RDS LIVE 방 전부 요약·여덟 집합·작품 집계로 복구되어 로비에 보임, `yris.room.restored{trigger=reconciler}`. 지원 목록에서 빠진 작품의 방은 `anime.cowatchTitleId`는 그대로, `anime.animeId`·`anime.title`의 `ko`·`en`·`coverAssetUrl`·`bannerAssetUrl`은 null, 회차는 `cowatchEpisodeId`만(`season`·`episode` null)으로 보이고 `facets`에는 없음 | FR-4, ARCH §6 D-8 |
| 32 | 신규 방 유예 | 생성 5초 된 방의 요약 없음(주입) | 복구하지 않음 | ARCH §6 D-8 |
| 33 | 복구·종료 경합 | 대조의 RDS 읽기 뒤 복구 전에 `end` 주입 | 방 키 없음, 로비에 없음(room-core RESTORED 재확인) | NFR-1, ARCH §6 D-8 |
| 33a | 읽기 사이 생성 | 대조가 요약을 읽은 뒤 RDS를 읽기 전에 새 방 생성 주입 | 새 방 키·요약·집합 그대로, 로비에 보임 | FR-4, ARCH §6 D-11 |
| 34 | 요약만 빠진 방 | 방 상태 hash는 있고 요약 없음 / 서비스가 요약을 만든 뒤 스크립트 전에 `end` 주입 | `RESTORED` — 요약·집합·작품 집계 복원, ERROR 로그, 요약에 비밀번호 해시 없음 / `ABSENT` — 요약·집합·작품 집계 변화 없음 | FR-4 |
| 35 | 끝난 방 청소 | RDS ENDED·종료 2분, 요약 남음 / 종료 30초 | 키 삭제·`RoomEnded` 재발행 1회·`cleaned{kind=ended}` +1 / 그대로 | ARCH §6 D-11 |
| 36 | RDS에 없는 방 | 요약만 있고 RDS 행 없음 | 요약 삭제·여덟 집합에서 제거·작품 집계 −1(0이면 두 hash에서 삭제)·방 키 넷 삭제, `RoomEnded` 0회, `cleaned{kind=missing-row}` +1 | ARCH §6 D-11 |
| 37 | 고아 청소 | 주입한 고아 멤버 / 청소 도중 새 방 생성 주입 | 여덟 집합 모두에 넣은 고아 한 방이 전부 사라짐·`cleaned{kind=orphan}` +1 / 새 방 멤버는 남음 | FR-4 |
| 38 | 잠금 | 두 인스턴스 동시 대조 / 소유자 사망 / 성공한 회차 직후 다른 인스턴스의 회차 / 실패한 회차 직후 | 하나만 실행 / TTL 뒤 다른 인스턴스가 이어받음 / 잠금이 남아 있어 건너뜀(30초에 한 번) / 잠금이 풀려 곧바로 이어받음 | ARCH §3 |
| 39 | 대체 프로파일 | `stub` 기동 직후 첫 대조 뒤 | 로비에 R1(224 이후 R2도)이 있고 R3은 없음 | 계약 9-1 |
| 40 | Redis 장애 | 로비 요청 / 대조 | 5xx / ERROR 뒤 다음 주기 재시도 | ARCH §5.1 |
| 41 | 반출 금지 | 검색·필터 요청의 앱 로그·지표 캡처(깨진 퍼센트 인코딩 검색어 `title=…%zz`·`cursor=%GG`의 400 경로 포함 — room-core 케이스 86) | 검색어·필터 값 없음, 검색 요청에만 생기는 지표 없음 | SD-9 |
| 42 | 생성 스크립트 실패 방 | 생성 스크립트 실패로 요약 없는 LIVE 방(10초 경과) | 대조가 복구해 로비에 보임(253의 빈 방 종료 전까지 — ARCH §7) | FR-4 |
| 43 | 요청 제한 없음 | 같은 클라이언트가 짧은 간격으로 200회 | 전부 200, 429 없음 | NFR-3, SD-17 |
| 44 | 작품 후보 `animeId` | A1(가이드를 이은 작품, `animeId` 9) 방과 A2(잇지 않은 작품) 방이 열린 로비 | `facets.animes`의 A1 항목 `animeId` 9, A2 항목 `animeId` null(키는 있음), 각 값이 같은 작품 방 요약의 `anime.animeId`와 같음, `anime-title`의 17·23 값이 `{animeId, title{ko, en}}` | FR-4 |
| 45 | 복구 경로의 `animeId` | 44 상태에서 ① Redis 비운 뒤 대조 1회 ② 방 상태 hash는 두고 두 방의 요약과 `anime-count`·`anime-title`의 17·23 필드만 지운 뒤 대조 1회(`lobby-summary-restore`) | 둘 다 `facets.animes`의 A1 `animeId` 9·A2 null이 44와 같음 | FR-4, ARCH §6 D-8 |

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 마이그레이션 없음. 대조의 RDS 조회는 `idx_room_live` 부분 인덱스로 열린 방(≤300)을 읽고, 요약에만 있는 방은 `uk_room_room_uid`로 그 ID만 다시 읽는다(§3.6).
- 로비 요청은 Redis만 읽는다(RDS로 대체 조회하지 않는다). 요약은 room-core 생성·복구·종료 스크립트와 이 문서의 패치·복원 스크립트만 쓴다.

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- FDH-222(선행): 키·점수 공식·생성/복구/종료 스크립트·`lock-release`·`RoomRestorer`(RESTORED 재확인 — 이 PR이 스크립트 결과 반환과 `trigger` 인자를 더한다, §3.6)·`RoomLifecycle.end`(재호출 멱등)·닉네임 해소기(100개 분할·연속 3번 실패 때 30초 차단·예외를 던지지 않음)·`common.exception`(이 PR이 모든 오류 응답에 `no-store`를 더한다 — cowatch-api 전 엔드포인트에 적용)·CORS·대체 구현 위에 선다. 방 상태 `createdAt`은 epoch ms 정수다(room-core §3.4). 생성 스크립트 `EXISTS`는 성공으로 본다(room-core).
- FDH-224: R2 고정 데이터(`created_at` 기동 2시간 전). 로비 비번방 케이스는 224 뒤에 돌거나 테스트가 방을 만든다. 요약에는 비밀번호 해시가 없다.
- FDH-260: 커서는 해석하지 않고 그대로 싣고, 400이 오면 첫 페이지부터 다시 부른다. 시청자순 겹침은 `roomId`로 거른다. 방 종류는 대문자로 보낸다. 검색어 길이는 §3.3과 같은 기준으로 센다. 작품 필터는 `cowatchTitleId`로 보내고 작품 후보도 이 값으로 가리킨다. 요약 `anime.animeId`·`anime.title`의 두 언어·`coverAssetUrl`·`bannerAssetUrl`은 null일 수 있다(§3.4). 메인 큰 카드·캐러셀 카드는 `bannerAssetUrl`(배너가 없으면 서버가 목록용 주소를 넣음), 로비 카드·순위 썸네일은 `coverAssetUrl`을 쓴다. 메인 블록은 공개방·시청자순 첫 응답 앞 5개다.
- FDH-253: `LobbyViewerCount.update`로 시청자 점수를 공급하고, `changeHost`로 `HostChanged`를 일으키며, 재발행된 `RoomEnded`를 멱등으로 소비한다. 대조가 복구한 방의 빈 방 타이머를 맞춘다 — 253 없이는 복구된 방이 로비에 남는다(운영 공개는 253과 함께).
- B: `EpisodeChanged`를 발행하고 `SyncStateProvider.current`를 제공한다(그전엔 대체 구현으로 「단독 검증 완료」). 이은 `animeId`·TMDB 작품명 `{ko, en}`·목록용·배너용 포스터 키 `coverAssetKey`·`bannerAssetKey`·회차 번호(TMDB 시즌·화)는 B의 작품 조회(계약 6-1 `CatalogClient.findSupportedTitle`·`SupportedTitle`)가 원천이다. 포스터 주소는 room-core가 붙인다(배너 대체 포함). C: 재발행된 `RoomEnded`를 멱등으로 소비한다.
- 공통 인프라: 여러 대 오토스케일 때 대조 잠금이 전제다.

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. 요청 record·검증, 커서 코덱(§3.2), 검색 정규화(§3.3)  (→FR-4)
- [ ] 2. `lobby-page`·`lobby-scan` 스크립트  (→FR-4)
- [ ] 3. `LobbyService`·`VisitorRoomController` — 집합 선택·검색 경로·`facets`·닉네임·`total`·캐시 헤더  (→FR-4, FR-9, FR-11, FR-12)
- [ ] 4. `RoomProjectionListener`·`lobby-summary-patch`  (→FR-4)
- [ ] 5. `LobbyReconciler`·`lobby-summary-restore`·`lobby-orphan-sweep`, 잠금·스케줄  (→FR-4, ARCH §6 D-8·D-11)
- [ ] 6. 설정·관측(§3.8)  (→SD-9)
- [ ] 7. room-core 확장 — `RoomRestorer` 결과(`RESTORED`·`SKIPPED`) 반환·`trigger` 인자, `common.exception` 모든 오류 응답에 `no-store`  (→FR-4)
- [ ] ✅ 체크포인트: 케이스 전부(가지 번호 포함), room-core·224·228 케이스 회귀(오류 응답 헤더 추가 포함)
- [x] 8. (yris-docs) 계약 — 4-2 로비 행에 `sort` 기본값·모르는 값 400·방 없는 작품 200 빈 목록, `visibility` 대문자, 커서가 조건에 묶이고 어긋나면 400·끝을 넘으면 빈 목록, `title` 규칙(정규화·공백 무시·빈 값 = 검색 없음·50자), `total` 의미, 필터 파라미터 `cowatchTitleId`, `facets` 정렬·개수 제한 없음, 요약 `anime`의 `cowatchTitleId`·`animeId`(nullable)·`nowEpisode`의 회차 참조 모양, 요약의 `status` LIVE·`endedAt` null·`host` 모양·닉네임 null 가능·작품 정보는 생성 때 저장한 값(지원 목록에서 빠져도 유지, 복구된 방은 null 가능 — 단건 스냅샷은 빠지면 null), `facets.animes[]`의 `cowatchTitleId`·`animeId`(nullable)·`title` `{ko, en}`, 검색 대상은 방제와 두 언어 TMDB 작품명, `Cache-Control`  (→FR-4)

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- 스크롤 중 `total`이 바뀔 수 있다 — 페이지마다 다시 센다.
- 고아 멤버가 있으면 한 페이지가 24개보다 적어도 `nextCursor`가 있을 수 있다. 대조가 30초 안에 치운다.
- 검색 경로는 고른 집합 전체(≤300)의 요약을 읽는다 — `yris.lobby.live.rooms`가 ARCH 규모 가정(열린 방 ≤300)을 넘으면 검색 색인(바이그램 등)을 ARCH에서 다시 본다.
- 대체 구현 기동 직후 첫 대조(약 5초) 전에는 로비가 비어 있다 — 수용.
- 생성 스크립트가 실패한 방은 대조가 복구해 253의 빈 방 60초 종료까지 로비에 보일 수 있다 — 수용(ARCH §7).
- 회차 투영을 놓치면(리스너 실패·대기열 거절·Redis 순간 오류) 다음 `EpisodeChanged`까지, 요약이 통째로 빠졌다면 대조가 복원할 때까지(그때 `current`로 다시 맞춘다) 옛 회차가 보인다 — 표시 전용 값이고 드물어 수용한다. 대조에서 방마다 동기화 상태를 다시 읽지 않는 것은 B 쪽 조회를 30초마다 300회씩 늘리지 않으려는 것이다.
