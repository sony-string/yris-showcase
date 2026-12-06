-- 0069 · publish 소유 · contract 스키마 확장 — 작품 등록 쓰기 계약 + 소스 매핑 큐 메타 노출.
--
-- 백킹 테이블 두 개는 다른 슬라이스 소유다(`onboarding_config` = orchestration 0025·0067 ·
-- `episode_source_mapping` = collect 0003·0038·0068). 이 파일은 그 위의 계약 함수·뷰만 등재한다.
--
-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 — register_onboarding_config(작품 등록·재등록)
-- ══════════════════════════════════════════════════════════════════════
-- 쓰기 계약 네 종 중 유일하게 구현이 없던 표면이다. 그동안 작품 등록은 계약을 우회해 테이블에 직접
-- INSERT하거나 환경변수로 주입해 왔고, 그래서 「필수 재료가 갖춰진 등록」이라는 판정이 어디에도
-- 없었다 — 결손 설정으로 잡을 돌리면 블록을 하나도 만들지 않은 채 성공으로 끝난다.
--
-- **등록 = 재등록(교정)**이다. 같은 작품을 다시 부르면 전체 항목이 덮인다(부분 갱신 아님) — 부분
-- 갱신 표면을 따로 두면 「이번에 안 넘긴 항목이 유지인가 초기화인가」가 호출자마다 달라진다.
--
-- ⚠️ 작품 제목은 입력 항목이 아니다 — 파이프라인이 수집해 작품 메타 테이블에 영속한다. 어드민 폼의
--    제목 칸은 외부 id 후보 검색의 질의어일 뿐이다.
-- ⚠️ 위키 진입점은 **호스트 단독**으로 받는다(`onepiece.fandom.com`). 스킴·경로가 섞이면 소스
--    어댑터가 만드는 API 주소가 작품마다 달라진다 — 형태를 계약 표면에서 좁힌다.
-- ⚠️ 삽입곡 원천 선언(`music_source`)은 소스 토글과 다른 축이다 — 토글은 「이 채널을 끌 수 있다」는
--    정지 스위치고 이 값은 「이 작품에 곡 목록 원천이 실재한다」는 선언이다. 삽입곡 블록은 이 값이
--    `none`이 아닌 작품에서만 고를 수 있다.
-- ⚠️ AniList id는 시즌별 목록이고 **비어 있을 수 없다**. 없는 채로 등록을 받아 두면 그 작품은 잡을
--    돌릴 때마다 조립 거부로 죽는다 — 실패를 등록 시점으로 당긴다.
-- ⚠️ 판정자 감사(actor_id)는 필수인데 PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를 두지
--    못한다 → 선례대로 DEFAULT NULL + 본문 NOT NULL 강제.
-- ⚠️ SECURITY DEFINER: 어드민 서버에는 raw 테이블 권한이 없다(부패 방지 계층).

CREATE OR REPLACE FUNCTION contract.register_onboarding_config(
    anime_id BIGINT,
    wiki_entrypoint TEXT,
    block_selection TEXT[],
    anilist_media_ids JSONB,
    tmdb_series_id BIGINT DEFAULT NULL,
    source_toggles JSONB DEFAULT NULL,
    music_source TEXT DEFAULT 'none',
    actor_id BIGINT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    -- 파이썬 `str.strip`과 같은 절단 집합(스페이스·탭·개행·비분할 공백·전각 공백).
    ws          TEXT := E' \t\n\r\f\v\u00A0\u3000';
    now_ts      TIMESTAMPTZ := now();
    clean_host  TEXT;
    clean_ids   JSONB;
    clean_tog   JSONB := COALESCE(register_onboarding_config.source_toggles, '{}'::jsonb);
    clean_music TEXT := COALESCE(NULLIF(btrim(register_onboarding_config.music_source), ''), 'none');
    n_total     INT;
    n_seasons   INT;
    n_valid     INT;
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(등록자 감사)';
    END IF;

    -- ── 위키 진입점 ──────────────────────────────────────────────
    clean_host := btrim(COALESCE(register_onboarding_config.wiki_entrypoint, ''), ws);
    IF clean_host = '' THEN
        RAISE EXCEPTION '위키 진입점이 비었다(필수 재료 — 결손 설정으로는 블록을 하나도 만들지 못한다)';
    END IF;
    IF clean_host ~ '[/[:space:]]' THEN
        RAISE EXCEPTION '위키 진입점은 호스트 단독이다(스킴·경로 금지): %', clean_host;
    END IF;

    -- ── 블록 선택 집합(생성 모수) ────────────────────────────────
    IF register_onboarding_config.block_selection IS NULL
       OR cardinality(register_onboarding_config.block_selection) = 0 THEN
        RAISE EXCEPTION '블록 선택 집합이 비었다(필수 재료 — 생성 모수가 공집합이면 잡은 뷰 0행으로 성공한다)';
    END IF;
    IF EXISTS (
        SELECT 1 FROM unnest(register_onboarding_config.block_selection) AS b(value)
        WHERE b.value NOT IN (
            'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
            'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table')
    ) THEN
        RAISE EXCEPTION '블록 어휘 밖 값: %', register_onboarding_config.block_selection;
    END IF;
    IF cardinality(register_onboarding_config.block_selection)
       <> (SELECT count(DISTINCT b.value) FROM unnest(register_onboarding_config.block_selection) AS b(value))
    THEN
        RAISE EXCEPTION '블록 선택 집합에 중복이 있다: %', register_onboarding_config.block_selection;
    END IF;

    -- ── AniList 시즌별 id 목록 ───────────────────────────────────
    IF register_onboarding_config.anilist_media_ids IS NULL
       OR jsonb_typeof(register_onboarding_config.anilist_media_ids) <> 'array'
       OR jsonb_array_length(register_onboarding_config.anilist_media_ids) = 0 THEN
        RAISE EXCEPTION 'AniList 미디어 id 목록이 비었다(형태 = [{"season": n, "media_id": n}, ...] — '
                        '자막·캐릭터 이미지 축이 이 값 없이는 서지 않는다)';
    END IF;
    -- 양성 판정 개수 대조 — 「위반 원소 없음」으로 쓰면 키가 통째로 빠진 원소를 통과시킨다.
    n_total := jsonb_array_length(register_onboarding_config.anilist_media_ids);
    n_valid := jsonb_array_length(jsonb_path_query_array(
        register_onboarding_config.anilist_media_ids,
        '$[*] ? (@.type() == "object"
                 && @.season.type() == "number" && @.season >= 1 && @.season.floor() == @.season
                 && @.media_id.type() == "number" && @.media_id >= 1
                 && @.media_id.floor() == @.media_id)'));
    IF n_valid <> n_total THEN
        RAISE EXCEPTION 'AniList 목록 원소 형태 위반(각 원소 = {"season": 양의 정수, "media_id": 양의 정수}): %',
            register_onboarding_config.anilist_media_ids;
    END IF;
    SELECT count(*), count(DISTINCT (e->>'season')::int)
      INTO n_total, n_seasons
      FROM jsonb_array_elements(register_onboarding_config.anilist_media_ids) e;
    IF n_total <> n_seasons THEN
        -- 한 시즌에 두 id면 어느 쪽으로 자막을 뒤질지가 호출 순서로 갈린다(조용한 비결정).
        RAISE EXCEPTION 'AniList 목록에 시즌 중복이 있다: %',
            register_onboarding_config.anilist_media_ids;
    END IF;
    -- 정규형으로 접어 저장한다 — 여분 키를 그대로 두면 읽는 쪽이 계약 밖 필드에 의존하게 된다.
    SELECT jsonb_agg(jsonb_build_object('season', (e->>'season')::int,
                                        'media_id', (e->>'media_id')::int)
                     ORDER BY (e->>'season')::int)
      INTO clean_ids
      FROM jsonb_array_elements(register_onboarding_config.anilist_media_ids) e;

    -- ── TMDB 시리즈 id(선택 — 없으면 한국어 회차 제목을 수집하지 않는다) ──
    IF register_onboarding_config.tmdb_series_id IS NOT NULL
       AND register_onboarding_config.tmdb_series_id < 1 THEN
        RAISE EXCEPTION 'TMDB 시리즈 id는 양의 정수다: %', register_onboarding_config.tmdb_series_id;
    END IF;

    -- ── 소스 토글(어휘 2종 · boolean 값) ─────────────────────────
    IF jsonb_typeof(clean_tog) <> 'object' THEN
        RAISE EXCEPTION '소스 토글은 객체다: %', clean_tog;
    END IF;
    IF jsonb_array_length(jsonb_path_query_array(
            clean_tog,
            '$.keyvalue() ? ((@.key == "subs" || @.key == "anilist_image")
                             && @.value.type() == "boolean")'))
       <> jsonb_array_length(jsonb_path_query_array(clean_tog, '$.keyvalue()')) THEN
        RAISE EXCEPTION '소스 토글 어휘·값 위반(어휘 = subs·anilist_image, 값 = boolean): %', clean_tog;
    END IF;

    -- 삽입곡 원천 선언(소스 토글과 다른 축) — 어휘 밖 값은 거부한다. `none`으로 조용히 접으면
    -- 오타 하나가 그 작품의 삽입곡 블록을 영영 못 고르게 만들고 아무도 이유를 모른다.
    IF clean_music NOT IN ('none', 'wiki_catalog', 'manual') THEN
        RAISE EXCEPTION '삽입곡 원천 어휘 밖 값(none|wiki_catalog|manual): %', clean_music;
    END IF;
    IF clean_music = 'none'
       AND 'music-releases' = ANY(register_onboarding_config.block_selection) THEN
        -- 원천 없는 작품이 이 블록을 고르면 잡은 완주하면서 그 블록만 빈 채로 남는다(조용한 0).
        RAISE EXCEPTION '삽입곡 블록을 골랐으나 곡 목록 원천 선언이 없다(music_source = none)';
    END IF;

    INSERT INTO onboarding_config (
        anime_id, wiki_entrypoint, block_selection, source_toggles,
        anilist_media_ids, tmdb_series_id, music_source, actor_id, updated_at)
    VALUES (
        register_onboarding_config.anime_id, clean_host,
        register_onboarding_config.block_selection, clean_tog,
        clean_ids, register_onboarding_config.tmdb_series_id,
        clean_music, register_onboarding_config.actor_id, now_ts)
    ON CONFLICT ON CONSTRAINT onboarding_config_pkey DO UPDATE
        SET wiki_entrypoint    = EXCLUDED.wiki_entrypoint,
            block_selection    = EXCLUDED.block_selection,
            source_toggles     = EXCLUDED.source_toggles,
            anilist_media_ids  = EXCLUDED.anilist_media_ids,
            tmdb_series_id     = EXCLUDED.tmdb_series_id,
            music_source       = EXCLUDED.music_source,
            actor_id           = EXCLUDED.actor_id,
            -- 기본값은 INSERT에만 걸린다 — 명시하지 않으면 재등록 시각이 첫 등록에 머문다.
            updated_at         = now_ts;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- v_source_mapping_queue 개정 — 소스측 제목·방영일 노출
-- ══════════════════════════════════════════════════════════════════════
-- 종전 큐는 내부 식별 코드와 실패 사유만 실어, 어드민이 「무엇을 확정하는지」를 화면에서 알 수 없었다.
-- 백킹이 실패 시점의 제목·방영일을 영속하게 됐으므로(0068) 그 세 값을 그대로 싣는다.
-- 기존 컬럼 순서·이름은 유지하고 **뒤에 덧붙인다** — 열 교체는 뷰 재정의가 거부된다.
CREATE OR REPLACE VIEW contract.v_source_mapping_queue AS
SELECT
    esm.anime_id,
    esm.source_id                        AS source,
    esm.source_key,
    esm.marker,
    esm.provenance_revision              AS source_revision,
    (esm.episode_ordinal IS NOT NULL)    AS is_resolved,      -- 산출값 — 이 뷰는 미해소분만
    esm.source_title_en,
    esm.source_title_ko,
    esm.source_air_date
FROM episode_source_mapping esm
WHERE esm.episode_ordinal IS NULL;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 테이블 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 뷰는 이름·소유가 그대로라 기존 SELECT 권한이 유지된다(재부여 불요).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION contract.register_onboarding_config(
            BIGINT, TEXT, TEXT[], JSONB, BIGINT, JSONB, TEXT, BIGINT) TO yris_admin_api;
    END IF;
END $$;
