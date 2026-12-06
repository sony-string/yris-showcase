# Architecture: 전역 데이터 모델 (Data Model)

| 항목 | 값 |
|---|---|
| 문서 ID | ARCH-data-model |
| 목적 | 1차 개발 기준 논리 DB·테이블 목록의 전역 스냅샷 — 스펙별 엔티티 발명 방지, Flyway V1의 출발점 |
| 작성자 | BE |
| 선행 문서 | `context/` (domain·architecture·decisions·constraints·ai-pipeline), `context/backend/backend-module.md` |
| 후행 문서 | 각 스토리 ARCH §4, guide 스펙(회차 번호 체계·태깅 입도 확정처), 서빙 ARCH(미작성) |
| 상태 | Draft |
| 최종 수정일 | 2026-10-07 |

> **소유권 규칙**: 이 문서는 확정된 전역 데이터 모델의 **스냅샷**이다. 변경 제안·검증은 각 스토리 ARCH §4(데이터 모델)에서 하고, 확정 시 이 문서에 승격한 뒤 ARCH는 참조로 전환한다(D-n 박제와 동일 패턴).
>
> **정규화 전 대략 리스팅이다.** 컬럼·키·인덱스 설계는 구현 담당이 스토리 ARCH·스펙에서 확정하고 여기로 승격한다.

---

## 0. 전제 — 확정 결정

| 근거 | 내용 |
|---|---|
| D-08 | 운영 PostgreSQL / 테스트는 계층 무관 PostgreSQL 단일 엔진(Testcontainers 공급 — [backend/testing.md](./backend/testing.md)) + Flyway(단일 `db/migration`) |
| **D-37** | 단일 PostgreSQL 인스턴스 + 논리 DB **3개**(`yris_core`·`yris_admin`·`yris_guide_gen`). **어드민 서버만 전 DB 직접 읽기·쓰기**, core·guide-generator는 자기 DB만. **서비스 간 사본·미러 테이블 금지** |
| **D-37 3·4항** | 작품 축(`anime`·`season`·`episode`)은 **`yris_core` 원본**(어드민이 직접 씀). **anime·guide PK 발급 = 어드민 단독**. 파이프라인 내부 식별자(`entity_id` 등)는 파이프라인이 자체 발급 — 두 체계 공존 |
| D-15 7항·D-10 | soft delete — 물리 삭제 금지·상태 컬럼·가시 상태 **화이트리스트** 조회(블랙리스트 금지). ⚠️ **개인정보 파기 예외**: 계정 귀속 행(`users`·`user_profiles`·`credential`·`guide_progress`·`guide_recent_view` + 동의 이력 `user_policy_consent` + 회원 이메일 `user_email`)은 탈퇴 시 **Soft-Delete + 30일 후 파기**(**D-15 7항 2026-07-21 개정** — 종전 "즉시 물리 삭제"(07-17)는 번복, 30일 파기 스케줄러는 후속). soft-delete 상태의 정본은 `users.deleted_at` 하나 — 자식 행은 부모를 따른다(ARCH-FDH-28 §6 D-1) |
| D-15 6항·AD-6 | 서비스 내부 물리 FK 허용. **논리 DB를 넘는 참조는 물리 FK 불가 → 논리 참조**(ID만). 어드민이 크로스 DB로 읽고 쓸 수 있게 된 뒤에도 불변(D-37 6항) |
| AD-11 | guide_progress·users(구 progress·account)는 `yris_core` 소유 (서버 측 세션 없음 — JWT 무상태, §2.5) |
| D-17 | 가이드 서빙 = 회차별 정적 페이지. 게이팅은 생성·게시 시점 |
| D-18 | admin 자체 인증(내부 계정 소수), 유저 auth는 yris-core-api 단독 |
| D-19 | 가이드 결과물·블록 원본 데이터는 **AWS DynamoDB**(BE 소유 — 게시 승격이 유일한 서빙-쓰기, AI는 스테이징까지). **테이블 설계(파티션/정렬 키·GSI)만 🔴미정** — 확정 후 이 문서로 승격 |
| C-2 | 원문(자막 등) 저장 금지 — 파생 사실만 |
| C-4 | 개인정보 최소 수집·분리·암호화 |

**전 테이블 공통**: ① 상태 컬럼 + 가시 상태 화이트리스트 조회(예외 — §0 표의 개인정보 파기 예외 테이블은 콘텐츠형 상태 머신 없이 `users.deleted_at` 기준 soft-delete 후 30일 파기) ② 타 논리 DB를 가리키는 컬럼은 논리 참조 표기.

## 1. 논리 DB 지도 (확정 — D-37)

| 논리 DB | 스키마 소유(Flyway) | 접근 | 보유 데이터 |
|---|---|---|---|
| `yris_core` | yris-core-api | core-api(읽기·쓰기) + **어드민(읽기·쓰기)** | users·user_profiles·credential·guide_progress·guide_recent_view·정책 3종·user_sanction + **작품 축 `anime`·`season`·`episode` 원본**(§2.2) + **공통 번역 테이블 `translation`**(저작 텍스트 i18n — D-43, 논리 DB당 1세트·DB 간 공유 없음) + 큐레이션·블록 노출 구성·검색 별칭 + **고객센터 문의**(`inquiry_category`·`inquiry`·`visitor_email`)와 회원 이메일 `user_email`(FDH-14). 작품 축·저작 텍스트·편성 구성의 쓰기 주체는 어드민이다 |
| `yris_admin` | yris-admin-api | 어드민 전용 | 어드민 고유 데이터 — 어드민 계정·조작 감사 로그 둘뿐(§2.1). 검수 판정·이력·명령은 여기 없고 `yris_guide_gen`에 계약 함수로 남는다(§2.3). **콘텐츠 본체(payload)는 `yris_guide_gen`(승인 전·미승인)·DynamoDB(게시본)에 있다 — D-19 저장소 생애주기** |
| `yris_guide_gen` | yris-guide-generator | 파이프라인(읽기·쓰기) + **어드민(읽기·쓰기 — 검수)** | 가이드 생성 파이프라인 스테이징 + **pgvector 임베딩**(§2.3). 이 DB가 곧 **벡터 DB**다 |
| ~~`yris_cowatch`~~ | — | — | **1차 열거에서 제외**(D-37 1항) — **3차(같이보기) 착수 시 4번째 논리 DB로 둔다** |

- **DynamoDB**(가이드 게시본 — D-19)는 엔진이 달라 이 3분할 **밖의 별도 스토어**다. 어드민이 쓰고(게시 승격) core-api가 읽는다.
- **사본·미러 금지(D-37 3항)**: 다른 서비스의 데이터를 보려고 복제한 테이블을 두지 않는다. 어드민은 필요한 DB를 **직접** 읽고 쓴다.

## 2. 테이블 리스팅 — 제안 (팀 미합의 — 채택 시 본문 승격)

> 네이밍: 작품 엔티티 = **`anime`** (기록은 [glossary.md](./glossary.md)).

### 2.1 `yris_admin` — 어드민 고유 데이터

> 작품 축(`anime`·`season`·`episode`)은 **여기 없다** — D-37 3항으로 `yris_core`로 옮겼다(§2.2). 어드민은 그 테이블에 크로스 DB로 **직접 쓴다**.

| 테이블 | 내용 |
|---|---|
| `admin_account` | 자체 인증 계정(D-18). `id`(TEXT PK)·`password_hash`(bcrypt 코스트 10 고정 CHECK)·`created_at`. 상태 컬럼·`deleted_at` 없음(계정 집합 고정 — 전 테이블 상태 컬럼 규약의 예외). 이 표를 참조하는 물리 FK 없음 — 검수·게시 이력의 행위자는 문자열 복사다 |
| `admin_audit_log` | 어드민 쓰기 조작 감사 로그(append-only·의미 단위 이벤트) — `actor_name`·`action`(닫힌 어휘 CHECK 없음)·`target_type`·`target_id`·`target_label`(삭제·개명 후에도 읽히는 이름 스냅샷)·`detail`(JSONB)·`created_at`. 대상 참조에 FK 없음(어느 DB의 표든 될 수 있음). 조작 커밋 확인 뒤 별도 트랜잭션 best-effort 기록 |

정본은 `yris-admin-api/src/main/resources/db/migration/`.

### 2.2 `yris_core` — 사용자 데이터 + 작품 축

> **작품 축이 여기 있는 이유**(D-37 3항): 주 소비자가 사용자 서빙(검색·메인 목록·회차 선택)인데 core-api는 크로스 DB 접근이 없다. 사본을 두는 대신 **원본을 소비처에 두고 어드민이 직접 쓴다** — 그래서 종전 사본 후보였던 `anime_catalog`·`season_catalog`·`episode_catalog`가 소멸했다.
> **PK 발급**(D-37 4항): `anime`·`guide` 본체의 채번은 **어드민 단독**이다. core-api는 이 테이블을 **읽기만** 한다(작품 축 한정 — 자기 소유 테이블인 users·guide_progress는 당연히 읽고 쓴다).

| 테이블 | 내용 |
|---|---|
| `users` 🟢 | 사용자(구 `account` — D-40 개칭). 인증 정체성만 — `uid`(**UUID v7 · UNIQUE — 대외 노출 식별자**, 내부 `id` 비노출·유니크 충돌 시 재발급 폴백 — ARCH-FDH-28 §6 D-10) · `name` · `profile_image_url`(OAuth 수집분 — 표시 전용·이미지는 프로필 커스텀 값의 폴백. 수집 3종 중 이메일은 `user_email`로 분리 — ARCH-FDH-14 §4.2) · `deleted_at`(NULL=활성 — soft-delete·30일 파기 기준 시각, D-15 7항) · `created_at` · `updated_at`. 구 선반영 컬럼 `country_code`·`gender`는 `user_profiles`로 이동. 재가입 = 새 행(ARCH-FDH-28 §4) |
| `user_profiles` 🟢 | 사용자 프로필(1:1 — `UNIQUE (user_id)`, 가입 트랜잭션에서 `users`와 동시 생성 — ARCH-FDH-28 §6 D-11). 수집 목적 3분류 — **법률**: `birth_date`(NOT NULL — 유일한 필수) / **내부 지표**: `country_code`·`gender`(NULL) / **편의**: `language`(NULL — 미저장 시 `Accept-Language` 추론값을 기본값으로만) · `nickname`+`nickname_code`(중복 허용 닉네임 + 서버 발급 태그, `UNIQUE (nickname, nickname_code)` — 표시 `#KR1233`) · `profile_image_url`(NULL — 1차 항상 NULL, default = users의 OAuth 이미지) · `created_at`·`updated_at`. 입력 = 가입 동의 모달, 수정 = 프로필 페이지 일괄(PRD-FDH-28 US-10) |
| `credential` 🟢 | 로그인 수단 — `user_id`(FK) · `provider`(GOOGLE/KAKAO/NAVER — 1차 활성 GOOGLE) · `provider_user_id`. **자체 시각·상태 컬럼 없음 — 수명·활성 판정은 부모 `users` 의존**. 계정 식별은 **`(provider, provider_user_id)` 쌍으로만**(이메일 자동 병합 금지 — [auth.md](./auth.md)). **DB 유니크 없음** — 활성 계정 유일성은 가입 트랜잭션의 애플리케이션 검사(ARCH-FDH-28 §6 D-1) |
| `user_email` 🟢 | 회원 이메일(FDH-14 — ARCH-FDH-14 §4.2). `user_id`(FK→users) · `credential_id`(FK→credential — 이메일을 준 자격 증명, 프로바이더 정보는 복사하지 않는다) · `email`(VARCHAR(320) — 평문, 보호는 RDS 저장 암호화) · `verified`(프로바이더의 소유 확인 신호 그대로) · `verified_at`(verified면 NOT NULL — CHECK) · `replaced_at`(NULL = 그 자격 증명의 현재 주소) · `created_at`·`updated_at`(= 로그인 동기화 시각). `UNIQUE (credential_id) WHERE replaced_at IS NULL`(자격 증명당 현재 행 하나) · `email` 유니크 없음. 주소가 바뀌면 새 행을 만들고, 옛 행은 문의가 가리키므로 계정 수명 동안 남아 계정 파기 때 함께 지운다 |
| `user_sanction` | **테이블 미생성**(마이그레이션 없음). 유저 제재 내역 — 계정 단위(users FK). 사유·기간 등 컬럼은 스펙에서. **실제 제재 방식·발동 사유는 🔴미정 — 2차에서 확정**(2026-07-07). 제재의 토큰 강제는 Redis 블랙리스트(§2.5 인증 행) — ⚠️ **RT만 등재라 "즉시"가 아니다**(2026-07-15 갱신): 이미 발급된 AT는 잔여 수명까지 살아 있고, 제재는 재발급이 막히는 시점부터 실효한다. **제재를 2차로 미루는 전제로 1차는 이 방식(RT 블랙리스트 = 재발급 차단)대로 구현**하고, 즉시 차단이 필요한 제재 방식을 2차에서 택한다면 그때 AT 검증 경로에 별도 통제를 넣는다. 채팅 모더레이션 페널티(3차 — §2.5)와 별개 |
| `guide_progress` 🟢 | 진행도 축(구 `progress`) — `user_id`(FK) · `episode_id`(**물리 FK→`episode`** — 회차 참조 단일화, 구 `anime_id`·`season`·`episode` 3컬럼 폐지) · `created_at`. **append-only 누적 이벤트 로그** — 선언마다 행 추가, **현재 진행도 = 작품별 최신 행 파생**(마지막 선언 우선·하향 허용 — D-31. 작품당 단일 값은 파생 계층에서 성립). `UNIQUE (user_id, episode_id, created_at)`(동일 이벤트 중복 차단·재전송 멱등) + `INDEX (user_id, created_at DESC)` |
| `guide_recent_view` 🟢 | 최근 조회 축(구 `bookmark`/`recent_view` — D-40 개칭 최종형) — 구조는 `guide_progress`와 동일(`user_id` · `episode_id` · `created_at`=조회 성립 서버 시각 · 같은 유니크/인덱스). 조회 성립마다 행 추가 — 이어보기 landing·정렬 = 작품별 최신 행 파생. 진행도와 **완전 독립 2축**(D-40 — 대소 제약·자동 상향 없음) |
| `policy` 🟢 | 정책 마스터(ARCH-FDH-28 §4 승격) — `slug`(UNIQUE — `privacy-policy`·`terms`) · `created_at`. 1차 2행 고정 |
| `policy_version` 🟢 | 정책 버전 — `policy_id`(FK) · `version` · `published_at`. `UNIQUE (policy_id, version)`. 최신 버전 = 발행 시각이 현재 이전인 행 중 최대 `version`. 등록·개정 = 어드민 「약관·처리방침」 화면(PRD-FDH-289). 작성 중 버전의 보관 방식은 🔴미정(ARCH-FDH-289 — `story/fdh-289-약관-처리방침-관리/decision.md` SD-7) |
| `user_policy_consent` 🟢 | 동의 이력(append-only — 수정·삭제 없음) — `user_id`(FK) · `policy_version_id`(FK) · `agreed_at`. 동의 당시 표시 언어는 기록하지 않는다(`lang` 없음). `INDEX (user_id)`(동의 버전 판정 조인) |
| `policy_document` 🟢 | 정책 본문(서버 저작 텍스트 — D-43) — `policy_version_id`(FK) · `lang`(ko·en) · `value`(TEXT) · `updated_at`. `UNIQUE (policy_version_id, lang)`(버전·언어별 1행). 서버가 본문을 내려줘 **배포 없이 교체**한다 — 교체는 새 버전 시행이고, **시행된 버전의 본문은 고치지 않는다**(`story/fdh-289-약관-처리방침-관리/decision.md` SD-1). 쓰기 = 어드민 「약관·처리방침」 화면(PRD-FDH-289) |
| `anime` 🟢 | 작품. **PK 발급 = 어드민**(D-37 4항 · `id` auto-inc). `title_translation_id`(FK→`translation` — 제목 ko/en/jp) · `genre_code` · `total_episodes` · `cover_asset_key`(NULL 허용 — S3 키 저장, 응답은 서버가 base 붙인 `coverAssetUrl`) · `publish_status`(opened\|closed — 허용값 검증은 앱, DB CHECK 없음 · 계층 규칙 아래) · `meta_published_at`(메타 게시 마지막 성공 시각 — 어드민 전용·서빙 미사용, NULL = 한 번도 올린 적 없음 = 블록 게시 차단 근거) · `list_badge`(목록 강조 — `new`\|`update`, NULL = 없음 · 허용값 DB CHECK · 어드민이 쓰고 서빙이 작품 목록 순서·배지에 읽는다 — `story/fdh-146-작품-게시/decision.md` SD-15). Fandom 식별자는 자연키·출처 표기(별도 외부식별자 테이블 미채택 — FDH-26 리뷰). ~~완결 여부(`is_completed`)~~ **제거**(소비처 없음). 쓰기 = 어드민, 읽기 = core-api |
| `season` 🟢 | `id` PK · `anime_id`(물리 FK) · `season_number`(시즌3 = 1·2·3 · 시즌 없는 작품 1 default, domain §1) · `UNIQUE (anime_id, season_number)`. **공개 축 없음** — 시즌 번호는 (작품, 시즌, 회차) 튜플의 좌표일 뿐이다(시즌 단위 여닫기 수요가 없어 제거). 쓰기 = 어드민 |
| `episode` 🟢 | **모델 A(surrogate)** — `id` PK · `anime_id`(물리 FK) · `season_id`(물리 FK) · `episode_number`(시즌 내 회차 — D-35) · `absolute_number`(작품 통산 경계 N — DynamoDB 게시본 키 축, `UNIQUE (anime_id, absolute_number) DEFERRABLE` · 튜플↔통산 변환은 한 클래스에만) · `title_translation_id`(FK→`translation` · TMDB 소싱) · `publish_status`(opened\|closed·계층). `UNIQUE(season_id, episode_number)`. 회차 지칭 튜플은 season 조인으로 (season_number, episode_number). 쓰기 = 어드민 |
| ~~`anime_popularity`~~ | **1차 미채택** — 집계형 인기 산정 대신 수동 큐레이션(§ 아래 `curation_*`)으로 표현(FDH-26 리뷰). 2차+ 재검토(전역 폐기 아님) |
| `curation_section` 🟢 | 메인 큐레이션 섹션(FDH-26 신규) — **데이터만 담는다**. `id`(auto-inc PK · 응답 미노출) · `slug`(UNIQUE — 안정 URL·조회/캐시 키, 예약 slug로 계산 섹션 흡수) · `title_translation_id`(NOT NULL UNIQUE FK→translation) · `section_subtitle_translation_id`(NULL UNIQUE FK→translation) · `created_at`·`updated_at`(마지막 저작 저장 시각 — 보관 섹션 정렬 축, 갱신은 어드민). 평문 title/subtitle·layout 컬럼 없음. ~~`display_order`·`publish_status`~~ **제거 — 게시 정책은 `curation_published`로 분리**(D-71, 2026-07-26). 쓰기 = 어드민(FDH-56), 읽기 = core-api |
| `curation_published` 🟢 | 큐레이션 섹션의 **게시 정책**(FDH-26 신규 · D-71). **행의 존재가 곧 게시**이고 게시 = INSERT · 철회 = DELETE다. `section_id`(**PK 겸 FK→curation_section · `ON DELETE RESTRICT`** — 게시 중인 섹션은 삭제가 막힌다) · `display_order`(NOT NULL · **`UNIQUE (display_order) DEFERRABLE INITIALLY IMMEDIATE`** — 전체 제약이라 재정렬이 가능하다. 종전 `curation_section`의 부분 유니크 인덱스를 대체) · `created_at`·`updated_at`(공통 규약 — **게시 이력용이 아니다**, 철회하면 행이 사라진다). **부가 컬럼 금지** — `unpublished_at` 같은 소프트 컬럼을 넣으면 유일성이 부분 인덱스로 되돌아가 `DEFERRABLE`이 불가능해진다(이력이 필요하면 별도 append-only 테이블). `ON CONFLICT` 사용 불가(DEFERRABLE 유니크는 중재자가 될 수 없다). 미게시 섹션에는 순서 자리가 없다 — "순서를 정하는 것 = 게시하는 것". 쓰기 = 어드민(FDH-56), 읽기 = core-api |
| `curation_item` 🟢 | 섹션 내 작품 카드(FDH-26 신규). `id` PK · `section_id`(FK→curation_section · **`ON DELETE RESTRICT`**) · `anime_id`(물리 FK→anime · **`ON DELETE RESTRICT`**) · `display_order` · `recommendation_reason_translation_id`(NULL UNIQUE FK→translation). `UNIQUE(section_id, anime_id)` · `UNIQUE(section_id, display_order)`(**비-DEFERRABLE** — 섹션 순서와 재정렬 규약이 다르다). status 없음(노출 = **`curation_published`에 섹션 행 존재** ∧ 작품 opened 파생 — D-71). 항목 제거 semantics(물리 vs soft)는 FDH-56 소유 미결 |
| `curation_release_event` 🟢 | 게시 구성 반영 이력(FDH-147 · append-only — 반영 한 번 = 행 하나). `id` · `applied_at`(DB 원천) · `actor_name` · `composition`(JSONB — 적용 후 게시 구성 스냅샷, 참조가 아니라 값이라 섹션 삭제·개명 뒤에도 읽힌다). 반영과 같은 트랜잭션으로 적재해 기록 누락이 없다. 쓰기 = 어드민 |
| `anime_block_layout`·`anime_block_layout_item` 🟢 | 블록 노출 구성 — 작품 층(FDH-145). 작품당 구성 1행(`UNIQUE (anime_id)` · CASCADE) + 항목(`block_type` VARCHAR(32) · `display_order` — `UNIQUE (layout_id, block_type)`, 순서 유니크는 DEFERRABLE). 블록 어휘 CHECK 없음 — 쓰기 경로가 표준 10종을 검증한다. 반영 = 층 전량 교체(편집본은 서버에 없다). 쓰기 = 어드민, 읽기 = core-api |
| `episode_block_override`·`episode_block_override_item` 🟢 | 블록 노출 구성 — 회차 층. 구조는 작품 층과 같다(`UNIQUE (episode_id)`). 행이 있으면 작품 층을 **통째로** 대신한다 — 합성·우선순위 없음, 상속 복귀 = 행 삭제 |
| `anime_alias` 🟢 | 검색 전용 별칭(FDH-27). `anime_id`(FK RESTRICT) · `alias`(VARCHAR(200) — 정규화 후 비지 않음 CHECK) · `alias_kind` · `lang_code` · `source_kind` · `created_at`. 표시 경로에 나가지 않고 매칭에만 참여한다. 정규화는 함수 `anime_search_norm`(NFKC → lower → 공백·구두점 제거) 하나가 소유한다. 쓰기 = 어드민 |
| `translation` 🟢 | 저작 텍스트 **공통 번역 테이블**(FDH-26 신규 — SD-1/LD-15, **`decisions.md` D-39 폐기 제안**). `id` PK(행 하나 = 번역 그룹) · `ko_text`·`en_text`·`jp_text` `TEXT` NULL(**언어 = 컬럼**, not-blank CHECK · `jp_text`는 컬럼만 있고 서빙 언어가 아니다 — D-26). 부모→번역 포인터(`<field>_translation_id` UNIQUE) · fresh-mint 1:1 · 고아 회수 = DB 트리거 · 읽기 = LEFT JOIN + 언어 컬럼 선택. `anime.title`·`episode.title`·큐레이션 저작 텍스트·문의 카테고리 라벨이 참조. ⚠️ FDH-28 `policy_document`(row-per-lang)와 저장 전략 상이 — 전역 i18n 재결정 필요 |
| `notify_subscription` 🟢 | 같이보기 알림 신청(FDH-26 신규 — 구 `notify_signup`). `id` PK · `purpose`(text 'cowatch' — 서버 고정) · `email`(text — **평문 저장**, dedup 키 겸용 · 암호화 미채택 리뷰 2026-07-24) · `created_at`. `UNIQUE(purpose, email)`. account 연결 없음(비로그인 신청 · D-32). |
| `inquiry_category` 🟢 | 문의 카테고리(FDH-14 — ARCH-FDH-14 §4.1). `slug`(UNIQUE — 경로 변수·Slack 채널 매핑 키) · `form_type`(요청 변형 = 폼 정의 종류 4종) · `label_translation_id`(UNIQUE FK→translation) · `description_translation_id`(NULL UNIQUE FK→translation) · `visitor_email_required`(NULL 허용 — 비회원 폼의 회신 이메일 필수 여부이고 **NULL 이면 회원 전용 창구**라 그 물음이 성립하지 않는다. 값의 있음이 곧 비회원 개방이며, 시드 여섯은 전부 값이 있다) · `hidden`(삭제 대신 숨김 — 기존 문의는 계속 가리킨다) · `display_order` · `created_at`·`updated_at`. 시드 6행. 쓰기 = SQL 수동, 읽기 = core-api·어드민 |
| `inquiry` 🟢 | 문의·신고(FDH-14 — §4.4). `category_id`(FK RESTRICT) · `submitter_type`(member·visitor) · `user_email_id`(NULL FK→user_email **ON DELETE SET NULL** — 회원 문의가 접수 당시 쓴 이메일 행, 제출 계정은 이 행에서 거슬러 찾는다) · `status`(received·in-progress·completed·no-reply-needed) · `title`·`content`·`requested_anime_title` · 신고 맥락 `episode_id`(NULL FK RESTRICT)·`block_type`·`report_type`·`report_lang` · `assignee_admin_id`(yris_admin 논리 참조) · `in_progress_at`·`closed_at`·`closing_note` · `created_at`·`updated_at`. CHECK: 비회원이면 `user_email_id` NULL · 상태별 스탬프. 어휘 CHECK 없음. 문의 본문·처리 이력은 파기하지 않는다. 쓰기 = core-api(접수)·어드민(상태 전환) |
| `visitor_email` 🟢 | 비회원 회신 이메일(FDH-14 — §4.3). `inquiry_id`(UNIQUE FK **ON DELETE CASCADE** — 문의당 0~1행) · `email`(VARCHAR(254) — 평문) · `created_at`(파기 기산). 접수일로부터 3년 지난 행을 core-api 파기 잡이 매일 지운다. 동의 컬럼·방문자 정체성 테이블 없음 |

> **FDH-26 스키마 리뷰 반영(2026-07-24)**: 작품 축·큐레이션·번역·알림의 위 서술은 FDH-26 스키마 리뷰에서 사용자 확정분이다 — 현재 **ARCH-FDH-26 §4와 일부 상이**(episode 정체성 = 모델 A · `publish_status` opened\|closed · 제목 → `translation` · `anime_external_reference` 미채택 · `notify_subscription` 평문·`email`). **ARCH-FDH-26 §4 갱신 필요**. FDH-28 소유 행(`users`·`credential`·`guide_progress`·`guide_recent_view`·`user_sanction`·정책 4종)은 이 리뷰 범위 밖 — 2026-07-25 스키마 개정(uid·credential 부모 의존·2축 누적 이벤트·동의 이력 lang 제거·`user_profiles` 신설)이 반영된 상태다(정본: ARCH-FDH-28 §4).
> **게시 상태 계층**(`publish_status` — anime·episode 두 축, 시즌 축은 제거됨): 값 = `opened`\|`closed`. 상위 **anime > episode** 우선·**비재귀**(상위 변경이 하위 status 값을 자동 수정하지 않음 — 실효 노출은 앱이 anime ∧ episode로 계산). **리뷰 status와 별개**(core-api 미관리)이며 **DB는 계층 제약을 강제하지 않는다**(앱 로직). 큐레이션 `publish_status`(draft\|published)·콘텐츠 블록 머신(§3)과도 무관한 축.
> **PK 규약**: 전 테이블 surrogate PK `id` = `bigint GENERATED BY DEFAULT AS IDENTITY`(≡ auto-increment). 예외: `anime_alias`·`curation_release_event`는 `BIGSERIAL`이다.
> **FDH-14 반영 시점**: `user_email`·`inquiry_category`·`inquiry`·`visitor_email` 신설과 `users.email` 삭제는 ARCH-FDH-14 확정분이다. 마이그레이션(V16·V17)은 core-api 구현과 함께 들어온다 — 정본은 `yris-core-api/src/main/resources/db/migration/`.

### 2.3 `yris_guide_gen` — 파이프라인 스테이징 + 벡터 (확정 — D-37 1항)

> 소유·쓰기는 **yris-guide-generator**, 어드민이 검수차 **크로스 DB로 직접 읽고 쓴다**(D-37 2항). `embedding`(pgvector)이 여기 있으므로 **이 논리 DB가 곧 벡터 DB**다.
>
> **테이블 목록의 정본은 이 문서가 아니다.** DDL은 `yris-guide-generator/migrations/`(번호순 raw SQL, 소유 매핑은 그 폴더 `README.md`), 어드민이 보는 계약 표면(`contract` 스키마의 뷰·함수·인자·거절 사유)은 `story/FDH-9/admin-contract-reference.md`가 정본이다. 아래는 역할 묶음만 적는다 — 테이블이 늘어도 이 표는 갱신하지 않는다.

| 역할 묶음 | 테이블 |
|---|---|
| 작품 축·등록 | `anime_meta` · `anime_meta_episode` · `episode_axis` · `episode_axis_exclusion` · `episode_source_mapping` · `onboarding_config` · `filler_list` · `filler_summary` |
| 원천·자막 | `wiki_profile` · `source_chunk`(자막 원문 저장 금지 — C-2) · `subtitle_source_entry` · `subtitle_fact` · `subtitle_mapping_issue` · `subtitle_absence_issue` · `subtitle_derive_status` · `reliability_score` · `enrichment_candidate` |
| 회차 사실(delta) | `delta_version` · `delta_fact` · `delta_active_pointer` — append-only 체인 + 활성 포인터 |
| 엔티티·이름·출연 | `entity` · `entity_name` · `entity_suspicion` · `character_cast` · `character_name` · `cast_gate_outcome` · `name_exposure_policy` |
| 글로서리·번역 | `glossary_entry` · `glossary_manual_term` · `translation_cache` |
| 요약·임베딩·입력 해시 | `reading_summary` · `reading_summary_isolation` · `embedding`(pgvector) · `process_input_hash` |
| 물질화 판·검수 | `materialized_view` · `materialized_view_active` · `view_review_reason` · `view_status_transition` · `view_suppression` · `view_rollback` · `review_command` · `semantic_review` · `quality_review` — 어드민 검수의 판정·이력·명령이 전부 여기 남는다 |
| 삽입곡·자산 | `anime_song` · `anime_song_issue` · `song_link` · `song_search_attempt` · `asset_character_image` · `asset_episode_title` |
| 잡 | `pipeline_job` · `pipeline_step_state` |

### 2.5 테이블로 만들지 않는 것

| 항목 | 이유 |
|---|---|
| `published_page` | 정적 페이지 산출물의 생성 주체·저장 위치·서빙 방식 자체가 서빙 ARCH 미결(D-17). 1차에선 `view_cache`와 사실상 동일 산출물 가능성 — 서빙 ARCH 논의 입력. 가이드 결과물 저장처로서의 DynamoDB(D-19)와 경계 협의 필요 |
| `golden_fewshot` | 블록당 최대 3개 수기 자산 + 루브릭 버전 = 해시(프롬프트+퓨샷) — 프롬프트와 같은 파일/레포 자산이 정합 |
| 같이보기·채팅 전체 | 2차+ (논리 DB는 **3차 착수 시 `yris_cowatch` 신설** — D-37 1항). **예외: 알림 신청 `notify_subscription`(§2.2)은 1차 `yris_core`에 실제 저장**(FDH-26) |
| 유저 리포트 기반 자동 수정 | 범위 밖(FDH-202). 신고 **접수·처리**는 `inquiry`(가이드 오류 신고 카테고리 — §2.2)에 있다. `block_data`의 soft-hide 상태값(`hidden` — §3)은 1차 스키마 포함(D-10 fail-safe는 신고 무관) |
| 챗봇·회차추론 | 2차+ — 무상태(P7)라 확정돼도 테이블 없음 |
| 모더레이션·페널티(채팅) | 3차. 단 계정 단위 제재 내역은 `user_sanction`(§2.2)으로 1차 스키마 포함 |
| 세션/refresh token | 인증은 **JWT 무상태** — 서버 측 세션·토큰 저장 없음. **폐기의 강제는 Redis 토큰 블랙리스트**(**RT의 `jti`만 등재 — AT는 미등재**, TTL = 남은 수명 — 발급 토큰 저장이 아닌 폐기 예외 목록이라 무상태 전제 유지). 등재 확인은 **재발급 시에만** 하므로, 폐기는 "즉시 차단"이 아니라 **AT 잔여 수명 안에 재발급이 막히며** 효력을 갖는다 (2026-07-15 갱신: AT·RT 모두 등재 → RT만). 인증 세부(클레임·수명·플로)의 정본은 [auth.md](./auth.md)(D-n 박제 대기) |
| 포인트·이모티콘 | 후순위 보류(구 D-09 — [product.md](./product.md) 기대효과 절) |

## 3. 콘텐츠 상태 전이 (정본 — [ai/ai-pipeline.md](./ai/ai-pipeline.md) §6.7)

```
draft → validated → approved(어드민 승인) → published(게시 승격)
                                              └─ (스포일러 의심 1건) → hidden(soft-hide, D-10) → 재검증 → published
```

- 조회는 가시 상태 화이트리스트(`status IN (published, …)`)로만 — published만 사용자 노출.
- **저장소 생애주기(D-19)**: 승인 전(draft/validated)·미승인(반려)은 **`yris_guide_gen` 스테이징**에 남고(미승인은 플래그로 구분), **approved→published만 DynamoDB로 승격**한다. 스테이징은 AI 파이프라인 생성·소유 + 어드민이 크로스 DB로 직접 열람(D-37 2항), 승격 후 DynamoDB는 어드민(쓰기)·core-api(조회) 공유.
- RDB `block_data` 메타의 상태 컬럼 표현(위 머신과의 매핑)은 DynamoDB 테이블 설계(D-19)와 함께 확정.
- 상태 변화의 전파(soft-hide → 정적 페이지 재생성)는 **경로가 아니라 트리거만 🔴미결**(D-17) — 어드민이 관련 DB에 직접 쓰므로 서비스 간 전파 메커니즘(이벤트·아웃박스)은 불요해졌다(D-37).

## 4. as-of-N 질의 패턴 (ai-pipeline §6.7·P1~P3)

게이팅이 걸리는 모든 읽기는 아래 패턴을 따른다. **수행 지점은 생성·게시 시점**(D-17) — 서빙 경로에 as-of-N 런타임 질의 없음.

1. **fold**: `max_episode_touched ≤ N`인 delta만 키별 최신으로 접음 — 스포일러 1차 권위, 결정적 코드
2. **resolve**: `entity_id → reveal_episode ≤ N` 중 최신 표시명(언어별). 가면↔본명 링크 반영
3. **embedding 검색**: 벡터 유사도 + as-of-N 게이트 — 미래 청크 원천 차단
4. **캐시 키 = 콘텐츠 해시**(N 이하 delta id + 이름 + 링크 + 요약 id + 파이프라인 버전) — stale 뷰 구조적 불가

## 5. 🔴 미결 (이 문서가 못 정하는 것)

| # | 미결 | 종속 |
|---|---|---|
| ~~1~~ | ~~파이프라인 스테이징의 논리 DB/인스턴스 토폴로지~~ → **해소(2026-07-15, D-37 1항)** — 단일 PostgreSQL 인스턴스 안의 **별도 논리 DB `yris_guide_gen`**으로 확정(pgvector 포함 = 벡터 DB). 어드민 열람은 **크로스 DB 직접 접근**(D-37 2항) | — |
| 2 | `published_page` 형태·귀속·생성 주체 | 서빙 ARCH |
| ~~3~~ | ~~yris_core 사본 3종(catalog·popularity) 존재 여부~~ → **해소(2026-07-15, D-37 3항)** — **사본은 폐지**하고 작품 축(`anime`·`season`·`episode`) **원본을 `yris_core`로 이관**했다(§2.2). `anime_popularity`는 사본이 아니므로 존치(산정 방식만 미결 — 아래 7번) | — |
| ~~4~~ | ~~회차 번호 체계~~ → **해소(2026-07-14, D-35)** — **(시즌, 시즌 내 회차) 튜플**, 시즌이 비교 1순위. FDH-28 진행도 비교가 먼저 필요해 ARCH-FDH-28이 선결 | — |
| 5 | 블록 게이팅 태깅 입도 — 회차형/누적형 | guide 스펙 |
| ~~6~~ | ~~`credential` 테이블 형태~~ → **해소(2026-07-14)** — `account`와 **분리된 별도 테이블**로 확정. 스키마는 §2.2 `yris_core` 참조(ARCH-FDH-28 §4) | — |
| ~~7~~ | ~~인기/추천 산정 방식~~ → **1차 수동 큐레이션으로 대체**(FDH-26 리뷰 — `curation_section`·`curation_item`, §2.2). 집계형 산정은 2차+ 재검토 | 제품 결정 |
| 8 | DynamoDB 반영(D-19 🟢 — 가이드 결과물·블록 원본은 DynamoDB, D-08 PostgreSQL의 예외) — **테이블 설계(파티션/정렬 키·GSI)만 미정**(소유·쓰기 경로는 D-19로 확정). 파티션 키가 사실상 **guide 식별자**이므로 그 값은 **어드민 발급 PK**(D-37 4항)를 따른다. 확정 시 `block_data`(§2.1)·`published_page`(§2.5) 서술 재작성 | D-19 세부·서빙 ARCH |
| 9 | **어드민 크로스 DB 트랜잭션 경계** — 접근 수단은 다중 DataSource + 단일 계정으로 확정(D-37 2항), 동기화 절차는 크로스 레포 계약 테스트 CI 게이트로 확정([backend/ci.md](./backend/ci.md) — 구 D-70). 남은 것은 `@Transactional` 경계·트랜잭션 매니저 바인딩(D-44 입력 제약)과 마이그레이션/릴리스 순서 세부 | D-44 · 백엔드 ARCH |
