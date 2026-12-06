# Spec: 가이드 페이지 — 서빙 (BE)

| 항목 | 값 |
|---|---|
| 문서 ID | SPEC-FDH-7-serving |
| 도메인 | BE |
| 목적 | 게시된 (작품·경계 N·언어·블록) 완성 뷰를 키 조회 1회로 읽어 작품 메타와 합성한 단일 응답을 내는 `guide` 도메인의 개발 명세 |
| 작성자 | 손의현 |
| 선행 문서 | PRD-FDH-7 (Approved) · ARCH-FDH-7 (**Review — 미승인 상태에서 작성**, 승급은 ARCH Approved 이후) |
| 후행 | CodeGen |
| 상태 | Review |
| 최종 수정일 | 2026-10-11 |

> ⚠️ **선행 ARCH가 Review 상태다**(사용자 위임 모드 강행 — 2026-07-29). ARCH의 미해소 🔴 중 이 슬라이스를 막는 "승인 대기"는 없다(SD-9·D-43 문면·TMDB TODO — 전부 이 슬라이스 비종속). ARCH가 Approved로 승급하기 전까지 이 SPEC은 Review를 넘지 못한다(상태 단조성).
>
> 🔁 **2026-07-30 개정**: Figma 정합 검사 채택분 2건 — ① 응답에 `anime.genreCode`(nullable) 추가(SD-12) ② `episode.prev`/`next`에 `title`(nullable) 추가(페이저 회차 제목 — D-22 예외). ARCH §5.1 동시 개정 · §3.2 원천 행 반영. 케이스 1([정상] 전 필드 조립)이 §3.2 전 필드를 검증하므로 케이스 신설 없음.

---

## 1. 개요 & 범위 (Scope & Links)

- 다루는 범위: `GET /v1/anime/{animeId}/guide` 엔드포인트 · `yris-core-api`에 `guide` 도메인 패키지 신설 · 작품 축 마이그레이션 2건(전역 정렬 + `absolute_number`) · 노출 제어 체인 AND · DynamoDB SDK 도입 · 게이팅-무판정 ArchUnit 룰
- 도메인: BE
- 연결: PRD [FR-1, FR-2, FR-9, FR-11, FR-13, NFR-4] / Architecture [ARCH §4.1 DynamoDB 물리 키, ARCH §4.2 작품 축, ARCH §5.1 조회 계약, ARCH §5.2 소비 계약, ARCH §6 LD-1·LD-5·LD-7·LD-10·LD-11·LD-14]
- **이 슬라이스가 하지 않는 것**: 착지 판정(비로그인 N=1 — PRD FR-1의 그 문장은 guide-shell의 착지 리다이렉트 몫, ARCH §6 LD-9) · 블록 표시 순서 부여(FE·`contracts/fe-view/` 소관 — 서빙은 Query 반환 순서 그대로) · 진행도 선언(`progress-declaration`) · DynamoDB 게시본 쓰기(admin-api — ARCH-FDH-9 §5) · 인물 이미지 노출 토글(`story/FDH-9/decision.md` SD-66 — 서빙 계층이 노출 설정을 보고, 꺼져 있으면 이미지 필드를 빼고 내린다는 결정이다. 노출 설정을 담을 테이블이 아직 없어 이 슬라이스는 키가 실려 온 이미지를 항상 주소로 바꿔 내린다)

## 2. 동작 명세 (Behavior Spec — EARS)

### 요구사항: 단일 조회 합성  (→FR-1, ARCH §6 LD-1·LD-10)
- WHEN 유효한 `(animeId, season, episode, lang)` 조회를 수신하면, THE SYSTEM SHALL ① `yris_core`에서 작품 메타·회차 해석(튜플→`absolute_number`)을 읽고 ② DynamoDB에서 뷰 아이템 Query 1콜 + 작품 메타 GetItem 1콜을 수행해 ③ ARCH §5.1 형태의 단일 응답을 반환한다.
- WHILE 응답을 조립하는 동안, THE SYSTEM SHALL 게이팅 판정·fold·LLM 호출·`payload` 재조립을 수행하지 않는다(`decisions.md D-17`·`D-20` — ARCH §6 LD-7).
- WHEN DynamoDB 두 호출을 수행하면, THE SYSTEM SHALL 작품 메타 GetItem을 PG 조회와 병렬로, 뷰 Query를 `absolute_number` 확정 후 실행한다(ARCH §7 성능 완화 — 직렬 3홉 금지).

### 요구사항: 인물 이미지 주소 조립  (→FR-7, SD-8)
- WHEN `character-graph` 블록의 `view` 또는 `fillerOverlay.view`에서 `characters[].image`가 문자열이면, THE SYSTEM SHALL 그 값(S3 객체 키)을 CDN base를 붙인 절대 URL로 바꿔 내린다 — 커버(`anime.coverAssetUrl`)와 같은 조립기를 쓴다(`backend/api.md` 에셋 규칙).
- WHILE 그 값을 바꾸는 동안, THE SYSTEM SHALL `image` 외의 필드·배열 순서·서빙이 모르는 필드를 그대로 둔다. `image`가 없는 인물은 없는 채로 나간다(FE가 이름칩으로 그린다 — `decision.md` SD-3).
- IF `image`가 빈 문자열이면, THEN THE SYSTEM SHALL 그 인물의 `image` 필드를 빼고 내린다 — base만 남은 URL은 이미지가 아니라 CDN 루트를 가리킨다.
- WHILE `character-graph`가 아닌 블록을 내리는 동안, THE SYSTEM SHALL 그 payload에 이 규칙을 적용하지 않는다.

### 요구사항: 인증 실패의 익명 강등  (→FR-2, NFR-4)
- IF `Authorization` 토큰이 없으면, THEN THE SYSTEM SHALL 익명 조회로 처리하고 부수효과 기록을 생략한다.
- IF 토큰이 만료·무효면, THEN THE SYSTEM SHALL **401로 승급하지 않고** 익명 조회와 동일하게 200 응답을 내며 부수효과만 생략한다(`auth.md` 유저 API fail-open — 열람 경로는 인증 이상에 닫히지 않는다).

### 요구사항: 준비 중 — 상향·하향 폴백 금지  (→FR-9, SD-4)
- IF 회차가 축에 실존하고 그 `(animeId, lang, N)` 뷰 아이템이 0건이면, THEN THE SYSTEM SHALL `200 + blocks: []`를 반환한다(대체 회차·대체 언어로 폴백하지 않는다).

### 요구사항: 공통 404 마스킹 · 노출 제어 체인 AND  (→FR-11, ARCH §4.2 주)
- WHEN 노출 여부를 판정하면, THE SYSTEM SHALL `anime`·`season`·`episode`의 `publish_status`를 **각각** 확인해 하나라도 `closed`면 비노출로 판정한다 — 계층이 **비재귀**라 상위 `closed`가 하위 값을 자동 수정하지 않으므로 세 값을 모두 본다(`data-model.md` 게시 상태 계층 — *"실효 노출은 앱이 체인 AND 계산"*).
- IF 작품이 없거나 · **체인 AND가 비노출이거나**(작품·시즌·회차 어느 층이든 `closed`) · `(season, episode)`가 회차 축에 없거나 · **작품 메타 아이템이 DynamoDB에 없으면(게시 이력 전무)**, THEN THE SYSTEM SHALL 상태코드·`type`·`title`·`detail`·헤더가 동일한 404 `guide-not-found`를 반환하고, 서버 로그에만 실제 사유를 남긴다(`backend/api.md` 마스킹 규칙).
- **`publish_status`와 게시본 존재는 다른 축이다** — 전자는 어드민 노출 제어, 후자는 콘텐츠 준비 상태다. 둘 다 통과해야 200이며, 게이팅(`decisions.md D-17`·ARCH §6 LD-7)과도 무관하다.

### 요구사항: 언어  (→FR-13, ARCH §6 LD-14)
- WHEN `lang=en|ko`를 수신하면, THE SYSTEM SHALL 그 언어의 물질화 뷰(`PK={animeId}#{lang}#{N}`)를 조회하고, 제목류(`anime.title`·`episode.title`)를 `translation`의 해당 언어 컬럼에서 해소한 **문자열 하나**로 내린다(응답에 translation id·ko/en 묶음 없음).
- IF `lang`이 누락되거나 `en|ko` 밖이면, THEN THE SYSTEM SHALL 400 `invalid-request`를 반환한다.

### 요구사항: 최근 조회 부수효과  (→ARCH §5.2, ARCH-FDH-28 §6 D-7)
- WHEN 조회가 200으로 성립하고 유효 토큰이 있으면, THE SYSTEM SHALL `progress` 서비스의 최근 조회 기록 연산을 interdomain 호출한다(D-16 룰 ⑤ — `dto.interdomain` record).
- WHEN 그 연산을 호출하면, THE SYSTEM SHALL **조회 과정에서 이미 해석된 `episode_id`를 그대로 넘기고**, 튜플을 재전달하거나 `progress` 쪽에서 재해석·재실존검증이 일어나게 하지 않는다 — 조회가 200으로 성립한 것 자체가 실존 증명이다(`ARCH-FDH-28 §6 D-7`). 진행도 선언(`PUT`)의 공개 계약이 튜플을 받는 것과 구분한다(그건 외부 입력이라 해석·검증이 필요하고, 이 훅은 내부 호출이라 불요).
- IF 기록 호출이 실패하면, THEN THE SYSTEM SHALL 예외를 삼키고 로그만 남기며 200 응답을 유지한다(best-effort — ARCH-FDH-28 §5 내부 훅).

## 3. 인터페이스 상세 (Interface Detail)

**(BE)** 계약 자체는 ARCH §5.0(URL)·§5.1(엔드포인트·응답 스키마·오류 카탈로그)이 정본이다 — 여기엔 구현 수준 정보만 더한다.

### 3.1 요청 검증 규칙 (400 `invalid-request` 사유)

| 파라미터 | 위치 | 규칙 | 위반 시 |
|---|---|---|---|
| `animeId` | path | `long` 양수 | 400 |
| `season` | query | `int` ≥ 1 · **필수** | 400 |
| `episode` | query | `int` ≥ 1 · **필수** | 400 |
| `lang` | query | `en` \| `ko` 정확 일치 · **필수**(기본값 없음) | 400 |

- `lang` 필수 근거: FE가 언어를 queryKey에 담아 보내는 것이 전역 규약(`backend/api.md` 언어 파라미터 절)이고, `decisions.md D-26`(en+ko 대칭)이라 서버가 기본 언어를 고를 근거가 없다 — 암묵 기본값은 FE 캐시 키와 어긋나는 사고 표면만 만든다.
- 검증은 컨트롤러 바인딩 계층에서 끝낸다 — 서비스에 형식 위반 입력이 들어가지 않는다.
- **URL 경로·쿼리 파라미터 이름은 컬럼 rename과 무관하게 유지한다**(`{season}`/`{episode}` · `?season=`/`?episode=`) — 경로는 SD-10이 확정한 인바운드 계약이라 FDH-26·27의 `navigate` 대상이고, 바꾸면 FE 라우트·쿼리 키·MSW 핸들러까지 파급된다. **정렬은 "DB 컬럼 ↔ 응답 본문 필드"에서만** 성립시킨다(§3.2).

### 3.2 응답 필드 원천 (조립 규칙 — ARCH §5.1 스키마의 구현)

| 필드 | 원천 | 조립 규칙 |
|---|---|---|
| `anime.title` | `anime.title_translation_id` → `translation` | `lang` 컬럼(`ko_text`/`en_text`) 선택 후 문자열만. NOT NULL(스키마 보장) |
| `anime.coverAssetUrl` | `anime.cover_asset_key` | 서버가 CDN base prepend한 절대 URL(`backend/api.md` 에셋 규칙 — base는 서버 설정). **nullable** — 키가 NULL이면 URL을 조립하지 않고 `null` |
| `anime.totalEpisodes` | `anime.total_episodes` | 그대로 |
| `anime.genreCode` | `anime.genre_code` | 그대로 — **nullable**(NULL이면 `null`). 코드값만 내린다(표시명은 FE 번들 — `decisions.md D-43` · SD-12. 조인·번역 없음) |
| `episode.seasonNumber`·`episodeNumber` | 요청 파라미터 | 검증 통과 값 그대로(D-35 튜플). **와이어 필드명은 컬럼명(`season_number`·`episode_number`)의 camelCase 짝**이다(2026-07-29 택일 — ARCH §5.1 개정) |
| `episode.title` | `episode.title_translation_id` → `translation` | `lang` 컬럼 선택. **nullable**(LD-14 — 소스가 제목을 안 준 작품) |
| `episode.prev`·`next` | `episode` 축 | `absolute_number` ±1 행의 튜플 + **`title`(nullable — 그 행의 `title_translation_id` 조인·`lang` 선택, 페이저 표시용 2026-07-30 확장)**. 축 경계면 `null`. **게시 여부와 무관**(D-22 노출 예외 — 회차 목록 자체는 게이팅 대상 아님 · `decisions.md D-40` — N에 상한 없음) |
| `publishedCeiling` | DynamoDB 작품 메타 아이템 | 저장값은 통산 N(ARCH-FDH-9 §4.4 "값 정규화: 통산화 N") — `EpisodeAxisResolver`로 튜플 변환해 내린다 |
| `blocks[]` | DynamoDB 뷰 아이템 Query | `SK`(blockType) 오름차순 그대로. `view`·`fillerOverlay`는 payload **무변환 통과** — 타입에 바인딩하지 않고 JSON 그대로 옮겨, 서빙이 모르는 필드가 보존된다. 값을 바꿔 내리는 곳은 아래 행 하나다 |
| `blocks[].view.characters[].image` (`character-graph` — `fillerOverlay.view` 포함) | 게시본 payload의 S3 객체 키 | 서버가 CDN base prepend한 절대 URL(`anime.coverAssetUrl`과 같은 조립기 — `decision.md` SD-8: 응답의 이미지 필드는 서버가 조립한 절대 URL이다). 필드가 없으면 없는 채로 내리고, 빈 문자열이면 필드를 뺀다 |

### 3.3 오류 응답 본문 (ProblemDetail 구현 상세)

- 400: `type="invalid-request"` · `title`·`detail`은 **위반 파라미터를 특정하지 않는 고정 문구**로 통일한다 — 파라미터별 상세를 내리면 404 마스킹 경로와의 응답 대칭이 깨질 표면이 늘 뿐, FE가 사유별 분기하지 않는다(형식 위반은 FE 버그다).
- 404: `type="guide-not-found"` · **여섯 사유**(작품 부재 · anime closed · season closed · episode closed · 회차 축 부재 · 게시 이력 전무) 모두 **같은 핸들러가 같은 바디를 생성**한다. 사유 판정 분기는 서비스 내부에 두되 응답 생성 지점은 한 곳 — 문구·헤더가 갈릴 물리적 가능성을 없앤다. 서버 로그에는 사유 enum(`ANIME_NOT_FOUND`·`ANIME_CLOSED`·`SEASON_CLOSED`·`EPISODE_CLOSED`·`EPISODE_NOT_FOUND`·`NEVER_PUBLISHED`)을 남긴다.
- 5xx(DynamoDB·PG 장애)는 전역 공통 처리(`backend/api.md`)를 따른다 — 이 슬라이스 고유 코드 없음. **부분 성공 응답은 없다** — 메타·뷰 어느 한쪽이라도 실패하면 페이지 단위 실패다(ARCH §6 LD-1 격리 단위 = 페이지).

**(FE)** 해당 없음 — BE 슬라이스. FE 소비 관점은 ARCH §5.1 "(FE) 소비 관점"과 `SPEC-FDH-7-guide-shell` 몫.

## 4. 수용 기준 & 테스트 케이스 (Acceptance & Test Cases)

> 테스트 티어: 통합 = `src/integrationTest`(Testcontainers — §6). C-1 연결 케이스(9·10·11)는 게이팅 불변식 검증이므로 회귀에서 제외 불가.

| # | 케이스 | 입력/조건 | 기대 결과 | 연결 |
|---|---|---|---|---|
| 1 | [정상] 전 필드 조립 | 게시본 5블록·메타 시딩, `lang=ko` | 200 · §3.2 전 필드 원천대로 · `blocks` 5건 SK 순 | (→FR-1) |
| 2 | [정상] payload 무변환 | 시딩한 `view` JSON에 서빙이 모르는 필드 포함 | 응답 `view` **JSON 의미 동등**(미지 필드 보존 — DDB Map은 키 순서 무보장이라 바이트 동등은 성립 불가. CodeGen 2026-07-30 정정) | (→FR-1, D-20) |
| 2b | [정상] 인물 이미지 주소 | `character-graph` 게시본 — `image` 키가 있는 인물 · 없는 인물 · 빈 문자열인 인물 · 서빙이 모르는 필드 포함, `fillerOverlay.view`에도 키 1건 | 키가 있는 인물의 `image` = CDN base + 키인 절대 URL(`view`·`fillerOverlay.view` 둘 다) · 없는 인물과 빈 문자열 인물은 `image` 필드 부재 · 그 밖의 필드는 JSON 의미 동등 | (→FR-7, SD-8) |
| 2c | [정상] 다른 블록은 그대로 | `character-graph`가 아닌 블록의 `view`에 `characters[].image` 모양의 값 | 값 그대로(주소 조립 없음) | (→FR-1, D-20) |
| 3 | [검증] 파라미터 형식 위반 | `season=0` · `episode=abc` · `animeId=-1` (각각) | 400 `invalid-request` · 고정 문구 | (→FR-1, ARCH §5.1) |
| 4 | [검증] lang 누락·미지원 | `lang` 없음 · `lang=jp` (각각) | 400 `invalid-request` | (→FR-13) |
| 5 | [404] 작품 부재 | 없는 `animeId` | 404 `guide-not-found` | (→FR-11) |
| 6 | [404] 비공개 작품 | `anime.publish_status='closed'` | 404 `guide-not-found` | (→FR-11) |
| 6b | [404] 비공개 **시즌** | anime opened + `season.publish_status='closed'` | 404 `guide-not-found` (체인 AND) | (→FR-11) |
| 6c | [404] 비공개 **회차** | anime·season opened + `episode.publish_status='closed'` | 404 `guide-not-found` (체인 AND) | (→FR-11) |
| 7 | [404] 회차 축 부재 | 실존 작품 + 없는 `(season, episode)` | 404 `guide-not-found` | (→FR-11) |
| 8 | [404] 게시 이력 전무 | 실존 작품·회차 + DDB 메타 아이템 없음 | 404 `guide-not-found` | (→FR-11) |
| 9 | [404 동일성] 마스킹 오라클 부재 | 케이스 5·6·6b·6c·7·8의 응답 캡처(**6사유 전량**) | 상태코드·`type`·`title`·`detail` 동일 · 본문은 **`instance` 제외 후 동일**(Spring이 `instance`=요청 URI를 echo — 같은 URI로 재현되는 사유끼리는 바이트 동일 유지. CodeGen 2026-07-30 정정) · 로그에만 사유 enum | (→FR-11, C-1) |
| 10 | [게이팅 무판정] 통과성 | 진행도 3화인 사용자 토큰으로 `episode=10` 조회(게시본 존재) | 200 · `blocks` 필터 없이 전량 — 진행도가 응답에 영향 0 | (→FR-1, C-1 · ARCH §6 LD-7) |
| 11 | [게이팅 무판정] 요청 N 그대로 | `episode=7` 요청 | DDB Query PK가 요청 해석값 N 그대로(변조·보정 없음) | (→FR-1, C-1) |
| 12 | [준비 중] 게시본 0건 | 메타 있음 + 그 N 뷰 아이템 0건 | 200 · `blocks: []` (404 아님·폴백 없음) | (→FR-9, SD-4) |
| 13 | [준비 중] ceiling 초과 실존 회차 | `publishedCeiling`=N5, 요청 N7(축 실존) | 200 · `blocks: []` | (→FR-9, SD-4) |
| 14 | [언어 독립] | ko 아이템만 시딩, `lang=en` 조회 | 200 · `blocks: []` (ko로 폴백 안 함) · 제목은 en 문자열 | (→FR-13, FR-9) |
| 15 | [익명 강등] 만료 토큰 | 만료 AT + 유효 요청 | 200 정상 응답 · `guide_recent_view` 기록 0건 · 401 아님 | (→FR-2, NFR-4) |
| 16 | [부수효과] 기록 성립·입력 | 유효 AT + 200 조회(케이스 12 준비 중 포함) | `guide_recent_view` 1행(ARCH-FDH-28 §6 D-7 — 200 = 성립) · 404 조회는 0건 · **DB 행의 `episode_id`가 조회 회차와 일치**(튜플 아님 — 스텁 인자 검사 대신 실경로 검증. CodeGen 2026-07-30: 실행이 더 강한 단언이라 스텁을 걷었다) | (→ARCH §5.2) |
| 17 | [부수효과] 실패 격리 | 기록 실경로를 실패시킴(`guide_recent_view` 제약 위반 유도 — 스텁 아님) | 200 유지 · 오류 로그 1건 | (→ARCH §5.2, NFR-4) |
| 18 | [prev/next] 경계·시즌 크로스 | 시즌1 마지막 화 조회 | `next` = 시즌2 1화 튜플 · 작품 첫 화 `prev=null` · 마지막 화 `next=null` · 미게시 다음 화도 non-null | (→FR-1, ARCH §6 LD-5) |
| 19 | [변환] 튜플↔N 왕복 | 다시즌 시딩(시즌1 24화·시즌2 23화) | `(2,5)→29→(2,5)` 왕복 일치 · `UNIQUE(anime_id, absolute_number)` 위반 시딩 거부 | (→FR-1, ARCH §6 LD-5) |
| 20 | [멱등] GET 반복 | 동일 요청 3회 | 동일 응답(부수효과 행은 이벤트 로그라 3행 — ARCH-FDH-28 §4 누적 로그, 응답 무영향) | (→FR-1) |
| 21 | [구조] ArchUnit | `guide` 패키지 정적 검사 | `progress` 의존은 interdomain 기록 연산 record뿐(진행도 조회·비교 서비스 의존 0) · reveal/gate류 유틸 의존 0 | (→ARCH §6 LD-7, C-1) |
| 22 | [마이그레이션] 정렬·신규 | V(정렬)·V(신규) 적용 | rename 후 스키마가 `data-model.md` §2.2와 일치 · `DEFERRABLE` 제약에서 중간 삽입 재정렬 UPDATE 일괄 성공 | (→ARCH §4.2) |

- SC-2(회차 선택→열람→선언 관통 데모)는 E2E 성격이라 이 표에 없다 — 슬라이스 통합 후 스토리 레벨 검증(guide-shell·progress-declaration과 합류).
- 응답 시간 단언 케이스는 **의도적으로 없다** — ARCH 열린 사항 "[미결 — FDH-10 종속] 관측 수단 부재"가 근거(값 없는 단언은 flaky만 만든다).

## 5. 데이터 / 상태 처리 상세 (Data & State Handling)

- 읽기 엔티티: `anime` · `season` · `episode`(각각 `publish_status` 포함 — 체인 AND) · `translation`(제목 해소) + DynamoDB 아이템 2종(ARCH §4.1). **이 슬라이스의 자체 쓰기 없음** — 부수효과 쓰기(`guide_recent_view`)는 `progress` 도메인 소유·소관이다.
- 상태 전이: 해당 없음 — 조회 전용. (`episode.publish_status` 확인 결과는 §8 참조)
- 트랜잭션 경계: PG 조회는 `readOnly` 단일 트랜잭션. 최근 조회 기록은 **응답 조립 완료 후** `progress` 서비스 호출 — 그 트랜잭션은 progress 소유이며 가이드 응답과 커밋 운명을 공유하지 않는다(실패 무시가 계약이므로 같은 트랜잭션이면 안 된다).
- 마이그레이션(파일 2개 — 버전 번호는 착수 시점 `develop` 기준 채번, ARCH §4.2 SQL이 정본):
  1. **전역 정렬**: `season.number→season_number` · `episode.number→episode_number` rename + `episode.anime_id`·`episode.title_translation_id` 추가 + **`season.publish_status`·`episode.publish_status`**(`VARCHAR(16) NOT NULL DEFAULT 'opened' CHECK IN ('opened','closed')` — 전역 🟢 형태. `anime`은 V1에 이미 있다). ⚠️ 착수 시점에 실물 `number` 컬럼을 읽는 코드가 `develop`에 생겼는지 재확인(ARCH §11 — 실측 `d642d82` 기준 없음). **`anime_id`의 `NOT NULL`은 3단 backfill**(`ADD` nullable → `season` 경유 `UPDATE` → `SET NOT NULL`)이다 — ARCH §4.2 SQL 원문(`ADD COLUMN ... NOT NULL`)은 비어 있지 않은 테이블에서 실패한다(CodeGen 2026-07-30 · V6 주석에 동일 기록).
  2. **신규분**: `episode.absolute_number` + `UNIQUE(anime_id, absolute_number) DEFERRABLE INITIALLY IMMEDIATE`.
  - **`anime.is_completed`는 만들지 않는다**(2026-07-29 택일) — ARCH §7이 "확인 후 없으면 추가"로 위임했으나, 확인 결과 전역 `data-model.md`가 "소비처 없음"으로 **의도적 제거**한 상태였고 **완결 여부를 1차 노출 대상에서 빼는 쪽**으로 정했다. 전역 스냅샷 무변경(제거 상태 유지)이고 PRD FR-3에서 그 항목을 걷는다(ARCH §7 역류 R-7).
  - 두 파일 다 V3와 같은 "임시분·이관 대상" 지위다(작품 온보딩 스토리가 서면 함께 이관 — ARCH §4.2).

## 6. 의존성 & 통합 지점 (Dependencies & Integration)

- **DynamoDB**: AWS SDK for Java v2 표준(저수준) 클라이언트 — payload가 무변환 통과라 Enhanced Client의 빈 매핑이 살 게 없다. 읽기 전용 자격(쓰기 권한 부재가 검증 대상 — ARCH §8). 테이블 물리명·용량은 `[범위 밖 — 인프라(FDH-10·FDH-63)]`, 로컬·테스트는 이름을 설정값으로 주입.
- **테스트 공급**: Testcontainers `amazon/dynamodb-local` — `testing.md`의 PG static 싱글턴 패턴을 그대로 확장(JVM당 1컨테이너). `testing.md`가 PG만 규정하고 DDB 공급은 무규정이라 이 슬라이스가 첫 선례다 — 전역 승격(`testing.md` 추가)은 관찰 후 /merge-decisions 계열로.
- **progress interdomain**: 최근 조회 기록 연산(ARCH-FDH-28 §5 내부 훅 — FDH-104 구현 완료분). 호출 방향 guide→progress, D-16 룰 ⑤. 테스트도 실경로를 태운다(CodeGen 2026-07-30 — 스텁 대신 DB 행 검증이 더 강하다). ⚠️ 착수 실측: FDH-104의 `RecentViewRecordCommand`가 (userId, season, episode) 튜플이었는데 ARCH-FDH-28 §6 D-7 계약은 `episode_id`다 — 호출자 0인 시점이라 **계약 쪽으로 정렬**(progress 소유 코드를 `(userId, episodeId)`로 수정, CodeGen 2026-07-30).
- **인증 필터**: 이 경로는 permitAll + optional 토큰 파싱 — 파싱 실패를 예외로 승급하지 않는 필터 구성(FDH-103 구현분 재사용, 신규 인증 진입점 발명 금지).
- **CDN base**: 서버 설정(`backend/api.md` 에셋 규칙) — 테스트는 더미 base.
- **작품 메타 캐시(ARCH §7 완화책의 이 슬라이스 몫)**: **1차 도입 안 함** — 완화는 병렬화(§2)까지만 쓴다. 근거: 1차 무트래픽 + 계측 수단 부재(FDH-10 종속)에서 캐시는 근거 없는 최적화이고 staleness 관리 표면만 추가한다. p95 실측이 생기고 위협이 확인되면 그때 도입한다(위치는 이미 확정 — 작품 메타는 회차와 무관해 캐시 대상이라는 ARCH §7 판단 유지).
- **FDH-9 게시본 실데이터**: 미도래 — 테스트는 ARCH §4.1 키 규약대로 자가 시딩(`contracts/fe-view/` 스키마를 참조해 payload 구성하되 필드 복제는 하지 않는다).

## 7. 작업 분해 (Implementation Tasks)

- [ ] 1. Flyway 마이그레이션 ① 전역 정렬(rename + `anime_id`·`title_translation_id`·`publish_status` ×2) — 착수 전 `develop` 실물 사용처 재확인  (→ARCH §4.2, FR-11)
- [ ] 2. Flyway 마이그레이션 ② `absolute_number` + DEFERRABLE 제약  (→ARCH §4.2, FR-1)
- [ ] ✅ 체크포인트: 기존 `test`·`integrationTest` 전체 green(rename 파급 0 확인) + 케이스 22
- [ ] 3. `guide` 도메인 스캐폴드(레이어드 패키지) + `EpisodeAxisResolver`(변환 단일 격리)  (→FR-1, ARCH §6 LD-5)
- [ ] 4. DynamoDB 설정·클라이언트 빈 + Testcontainers `dynamodb-local` 통합 티어 배선  (→FR-1)
- [ ] 5. 조회 서비스 — PG 합성 · 병렬 GetItem · **노출 제어 체인 AND** · 404 사유 판정(6사유·단일 응답 생성 지점) · 준비 중 판정  (→FR-1·9·11)
- [ ] 6. 컨트롤러 + 바인딩 검증(§3.1) + ProblemDetail(§3.3)  (→FR-11·13)
- [ ] ✅ 체크포인트: 케이스 1~14 green
- [ ] 7. optional 인증 배선 + 최근 조회 interdomain 훅(best-effort)  (→FR-2, ARCH §5.2)
- [ ] 8. ArchUnit 룰 — guide 패키지 게이팅-무판정·의존 제한  (→ARCH §6 LD-7)
- [ ] ✅ 체크포인트: 케이스 15~21 green + 전체 회귀

## 8. 엣지 케이스 & 오류 처리 (Edge Cases & Error Handling)

- DDB 어느 한 호출 실패·타임아웃 → 전역 5xx(부분 응답 없음 — LD-1 페이지 격리). 재시도는 SDK 기본 정책만, 서버 자체 재시도 없음(클라이언트 리로드가 복구 경로 — ARCH §5.1 FE 소비 관점).
- `publish_status` 확인 결과(ARCH §4.2가 이 SPEC에 위임): **어긋남 문제가 아니라 축이 다르다** — `publish_status`는 어드민 노출 제어, DynamoDB 게시본 존재는 콘텐츠 준비 상태다. 어느 쪽이 "이기는" 관계가 아니라 **둘 다 통과해야 200**이다(체인 AND — §2). 노출 제어가 통과했는데 게시본이 없으면 그건 404가 아니라 "준비 중"(200+`[]`)이고, 게시본이 있는데 `closed`면 404다.
- `blocks` 표시 순서: 서빙은 SK(blockType) 오름차순 그대로 — 의미적 순서 부여는 FE·`contracts/fe-view/` 소관(서빙이 순서를 만들면 조립 없음 원칙 침식).
- 케이스 13 역방향 — `publishedCeiling`이 요청 N보다 낮은데 뷰 아이템이 존재(게시·메타 불일치): 아이템이 있으면 내린다 — 게시본 존재가 원천이고 ceiling은 표시 정보다(판정에 쓰지 않는다 — ARCH §5.1 "판정 근거는 응답 자체").
- 준비 중(200+`[]`)도 최근 조회 기록 대상이다 — ARCH-FDH-28 §6 D-7의 정의(200 = 성립)가 그대로 적용되며, "잘못 클릭 즉시 이탈도 기록"이 의도된 동작이라는 판단도 그쪽 문서가 이미 내렸다.
- 대형 payload(아이템당 상한 400KB — ARCH-FDH-9 §4.4): 무변환 통과라 서버 메모리 외 처리 없음. 응답 압축은 전역 서버 설정 소관.
