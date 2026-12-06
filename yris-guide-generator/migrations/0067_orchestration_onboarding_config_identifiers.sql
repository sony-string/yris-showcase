-- 0067 · orchestration 소유 · `onboarding_config` 확장 — 작품 외부 식별자 유입 + 죽은 파라미터 제거.
--
-- 등록 설정에 **소스별 외부 식별자 자리가 없었다**. 파이프라인은 AniList 미디어 id 없이는 자막
-- 트랙도 캐릭터 이미지 축도 세우지 못해 잡 조립 자체를 거부하는데, 그 값을 넣을
-- 컬럼도 등록 함수 입력 항목도 없어서 실행할 때마다 사람이 환경변수로 손 주입해 왔다. 등록이
-- 유일한 유입 경로가 되려면 컬럼이 먼저 있어야 한다.
--
-- ⚠️ AniList id는 **작품당 하나가 아니다**: 시즌제 작품은 시즌마다 별개 항목이고(진격의 거인 1기·
--    2기·3기가 각각 다른 id, 프리렌도 별도 항목) 자막 원천의 엔트리도 시즌 단위로 갈린다.
--    작품당 1 id를 전제하면 자막·이미지 커버리지가 등록한 한 시즌으로 조용히 좁아진다. 그래서 이
--    컬럼은 **시즌별 목록**이다. 단일 항목뿐인 작품(원피스)은 원소 1개짜리 목록으로 표현된다.
--
-- ⚠️ 목록 원소에 **시즌 번호를 명시**하고 배열 순서로 시즌을 유추하지 않는다. 시즌 번호는 1..N로
--    연속한다는 보장이 없고(분할 쿨·특별편), 순서 = 시즌이라는 암묵 규칙은 어긋나도 아무 신호를
--    내지 않은 채 다른 시즌의 자막을 끌어온다. 시즌 로컬 번호를 통산으로 옮기는 오프셋은 여기
--    담지 않는다 — 그 값은 수집한 회차 축(시즌·시즌 내 번호)에서 파생되며, 등록 입력으로 두면
--    사람이 적은 숫자와 수집한 축이 어긋날 때 어느 쪽이 참인지 알 수 없어진다.
--
-- ⚠️ **작품 제목은 등록 파라미터가 아니다** — 파이프라인이 AniList 타이틀 3종과 TMDB 한국어 제목을
--    이미 수집해 작품 메타 테이블에 영속한다. 뷰에 실리는 작품명은 그 테이블에서 읽는다. 어드민
--    폼의 제목 입력란은 외부 id 후보를 검색하기 위한 질의어일 뿐 영속 대상이 아니다.
--
-- ⚠️ 위키 호스트는 신설하지 않는다 — `wiki_entrypoint`가 같은 값이다. 두 자리를 두면 한쪽만 고친
--    작품이 생기고 어느 쪽이 참인지 알 수 없어진다. 값 형태는 **호스트 단독**으로 좁힌다(등록 함수가
--    스킴·경로를 거부한다). 기존 행이 URL을 담고 있을 수 있으므로 스키마 제약은 비공백만 유지한다.

ALTER TABLE onboarding_config
    ADD COLUMN IF NOT EXISTS anilist_media_ids JSONB;   -- [{"season": n, "media_id": n}, ...]

ALTER TABLE onboarding_config
    ADD COLUMN IF NOT EXISTS tmdb_series_id BIGINT;     -- TMDB 시리즈 id(NULL = 한국어 회차 제목 미수집)

-- 등록자 감사 — 나머지 쓰기 계약 함수와 같은 규율(누가 이 작품의 생성 모수를 정했는가). 등록 함수가
-- 필수로 받아 채우고, 스키마는 기존 행 때문에 NULL을 열어 둔다.
ALTER TABLE onboarding_config
    ADD COLUMN IF NOT EXISTS actor_id BIGINT;

-- ══════════════════════════════════════════════════════════════════════
-- 삽입곡 원천 선언 — 소스 토글과 **다른 축**이다.
-- ══════════════════════════════════════════════════════════════════════
-- 소스 토글은 「이 수집 채널을 끌 수 있다」는 정지 스위치고, 이 컬럼은 「이 작품에 곡 목록 원천이
-- 실재한다」는 등록 선언이다. 둘을 한 자리에 겹쳐 두면 토글 어휘를 좁힐 때 선언까지 함께 사라진다.
-- 삽입곡 블록은 이 값이 `none`이 아닌 작품에서만 고를 수 있고, 값의 종류가 그 블록 delta를 결정론
-- 경로로 뽑을지를 가른다.
--
-- ⚠️ 참·거짓이 아니라 **어휘**인 이유: 원천은 갈아 끼운다. 곡 목록 원천이 전용 API로 바뀌면 어휘에
--    값 하나를 더하는 것으로 끝나지만, 참·거짓 컬럼이면 그때 컬럼 자체를 다시 갈아야 한다.
-- ⚠️ 기본값은 `none`이다 — 선언 없는 기존 행이 「원천 있음」으로 읽히면 가드가 무증상으로 꺼진다.
ALTER TABLE onboarding_config
    ADD COLUMN IF NOT EXISTS music_source TEXT NOT NULL DEFAULT 'none';

ALTER TABLE onboarding_config
    DROP CONSTRAINT IF EXISTS onboarding_config_music_source_ck;
ALTER TABLE onboarding_config
    ADD CONSTRAINT onboarding_config_music_source_ck CHECK (
        music_source IN ('none', 'wiki_catalog', 'manual')
    );

-- ══════════════════════════════════════════════════════════════════════
-- 죽은 등록 파라미터 제거 — 소비처가 한 번도 없었다.
-- ══════════════════════════════════════════════════════════════════════
-- 필러 구간은 수집이 위키 신호 2채널로 자동 판정한다(어드민이 구간을 손으로 적는 축이 아니다).
-- 시즌 매핑 폴백도 읽는 코드가 없다 — 남겨 두면 어드민 폼에 "채워도 아무 일도 일어나지 않는 칸"이
-- 남고, 그 칸을 채운 운영자는 자기가 무언가를 설정했다고 믿는다.
ALTER TABLE onboarding_config DROP COLUMN IF EXISTS filler_arc_groups;
ALTER TABLE onboarding_config DROP COLUMN IF EXISTS season_mapping_fallback;

-- ══════════════════════════════════════════════════════════════════════
-- 형태 제약 — 등록 함수 검증의 스키마측 이중 방어(코드 레이어 검증 병행 규약).
-- ══════════════════════════════════════════════════════════════════════
-- 배열·비공집합 + 모든 원소가 {season, media_id} 양의 정수 객체. **양성 판정 개수 = 전체 개수**로
-- 쓴다: 부정 판정(「위반 원소가 없다」)은 키가 아예 빠진 원소에서 비교가 미지로 접혀 통과한다.
ALTER TABLE onboarding_config
    DROP CONSTRAINT IF EXISTS onboarding_config_anilist_media_ids_ck;
ALTER TABLE onboarding_config
    ADD CONSTRAINT onboarding_config_anilist_media_ids_ck CHECK (
        anilist_media_ids IS NULL OR (
            jsonb_typeof(anilist_media_ids) = 'array'
            AND jsonb_array_length(anilist_media_ids) > 0
            AND jsonb_array_length(jsonb_path_query_array(
                    anilist_media_ids,
                    '$[*] ? (@.type() == "object"
                             && @.season.type() == "number" && @.season >= 1
                             && @.season.floor() == @.season
                             && @.media_id.type() == "number" && @.media_id >= 1
                             && @.media_id.floor() == @.media_id)'
                )) = jsonb_array_length(anilist_media_ids)
        )
    );

-- 시즌 중복(같은 시즌에 두 id)은 이 층에서 못 막는다 — CHECK에 부질의를 못 쓴다. 등록 함수와
-- 파이썬 레코드가 막는다.

ALTER TABLE onboarding_config
    DROP CONSTRAINT IF EXISTS onboarding_config_tmdb_series_id_ck;
ALTER TABLE onboarding_config
    ADD CONSTRAINT onboarding_config_tmdb_series_id_ck CHECK (
        tmdb_series_id IS NULL OR tmdb_series_id >= 1
    );

-- ══════════════════════════════════════════════════════════════════════
-- 소스 토글 어휘 = subs · anilist_image 2종.
-- ══════════════════════════════════════════════════════════════════════
-- 음악 검색 채널(Spotify)과 위키 음악 카탈로그는 **끌 이유가 없어서** 어휘에서 뺀다: 전자는 링크
-- 후보를 찾는 검색 채널이라 콘텐츠 축이 아니고, 후자는 표가 없는 위키에서 어차피 공집합이다.
-- 어휘 밖 키를 받아 두면 어드민 화면에 실제로는 아무것도 끄지 못하는 스위치가 생긴다.
-- 값은 boolean만 — 문자열 "off"가 들어오면 파이썬 `bool`이 참으로 읽어 저작권 토글이 뒤집힌다.
ALTER TABLE onboarding_config
    DROP CONSTRAINT IF EXISTS onboarding_config_source_toggles_ck;
ALTER TABLE onboarding_config
    ADD CONSTRAINT onboarding_config_source_toggles_ck CHECK (
        source_toggles IS NULL OR (
            jsonb_typeof(source_toggles) = 'object'
            AND jsonb_array_length(jsonb_path_query_array(
                    source_toggles,
                    '$.keyvalue() ? ((@.key == "subs" || @.key == "anilist_image")
                                     && @.value.type() == "boolean")'
                )) = jsonb_array_length(jsonb_path_query_array(source_toggles, '$.keyvalue()'))
        )
    );
