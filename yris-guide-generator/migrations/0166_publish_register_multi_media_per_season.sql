-- 0166: 등록 계약이 한 시즌에 AniList 항목 여럿을 받는다 — 파트 분할 시즌의 등록 표면.
--
-- 방영 시즌 하나가 AniList에서는 파트마다 별개 항목인 작품이 있다(진격의 거인 3기·4기 — Part 1·Part 2
-- 각각 다른 id, subs 엔트리도 그 항목 단위). 종전 함수는 「한 시즌에 두 id면 어느 쪽으로 자막을
-- 뒤질지가 갈린다」는 이유로 시즌 중복을 거부했는데, 페처는 이미 등록된 항목을 **전부** 순회하고
-- 파일마다 유래 시즌을 찍으므로 그 우려는 성립하지 않는다. 남는 것은 같은 (시즌, id) 쌍의 중복뿐이다.
--
-- 마이그레이션은 불변 장부라 0133의 정의를 그대로 받아 시즌 유일 검사 한 자리를 쌍 유일로 바꾸고
-- 정규형 정렬에 미디어 id 축을 더한 **전문 교체**다. 읽기 뷰·타 함수·호출 형태는 그대로다.

CREATE OR REPLACE FUNCTION contract.register_onboarding_config(
    anime_id BIGINT,
    wiki_entrypoint TEXT,
    block_selection TEXT[],
    anilist_media_ids JSONB,
    tmdb_series_id BIGINT DEFAULT NULL,
    source_toggles JSONB DEFAULT NULL,
    music_source TEXT DEFAULT 'none',
    actor_name TEXT DEFAULT NULL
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
    n_pairs     INT;
    n_valid     INT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(등록자 감사)';
    END IF;

    -- ── 위키 진입점 ──────────────────────────────────────────────
    -- 어드민은 주소창에서 복사해 붙인다 — 스킴·경로·끝 슬래시가 붙은 형태가 정상 입력이다.
    -- 종전에는 그런 값을 거부했는데, 거부는 사람에게 「무엇을 지우라는 것인지」를 말해 주지 못하고
    -- 저장되는 값도 결국 호스트 하나뿐이라 받아서 벗겨 내는 편이 맞다. 파이프라인은 이 값에
    -- 스킴과 API 경로를 스스로 붙이므로(https://{호스트}/api.php) 저장 형태는 호스트여야 한다.
    clean_host := lower(btrim(COALESCE(register_onboarding_config.wiki_entrypoint, ''), ws));
    IF clean_host = '' THEN
        RAISE EXCEPTION '위키 진입점이 비었다(필수 재료 — 결손 설정으로는 블록을 하나도 만들지 못한다)';
    END IF;
    -- 스킴 제거 — **슬래시 둘을 요구한다**. 슬래시 없이 `이름:`만 벗기면 `호스트:포트` 형태의
    -- 호스트를 스킴으로 오인해 포트 번호만 남는다(`onepiece.fandom.com:443` → `443`).
    clean_host := regexp_replace(clean_host, '^[a-z][a-z0-9+.-]*://', '');
    clean_host := regexp_replace(clean_host, '^[^@/]*@', '');   -- 사용자 정보
    clean_host := split_part(clean_host, '/', 1);               -- 경로
    clean_host := split_part(clean_host, '?', 1);               -- 쿼리
    clean_host := split_part(clean_host, '#', 1);               -- 프래그먼트
    clean_host := split_part(clean_host, ':', 1);               -- 포트
    -- 남은 것이 호스트 모양인지 본다. 점이 없는 값은 위키 이름만 붙여 넣은 경우라(실측 가능한
    -- 오입력) 여기서 끊는다 — 통과시키면 등록은 성공하고 수집만 조용히 0건이 된다.
    IF clean_host !~ '^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$' THEN
        RAISE EXCEPTION '위키 진입점에서 호스트를 얻지 못했다(예: onepiece.fandom.com): %',
            register_onboarding_config.wiki_entrypoint;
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
    -- 한 시즌에 항목 여럿을 받는다 — 방영 시즌 하나가 AniList에서는 파트마다 별개 항목이다
    -- (진격의 거인 3기 = Part 1·Part 2 두 항목). 시즌 유일을 강제하면 그 시즌의 뒷부분 자막·
    -- 캐릭터 축이 등록 자체에서 잘린다. 거부하는 것은 **같은 (시즌, id) 쌍의 중복**뿐이다 —
    -- 같은 항목을 두 번 넣으면 같은 엔트리를 두 번 뒤지고 파일 목록이 두 벌이 된다.
    SELECT count(*), count(DISTINCT ((e->>'season')::int, (e->>'media_id')::int))
      INTO n_total, n_pairs
      FROM jsonb_array_elements(register_onboarding_config.anilist_media_ids) e;
    IF n_total <> n_pairs THEN
        RAISE EXCEPTION 'AniList 목록에 같은 (시즌, 미디어 id) 쌍이 두 번 있다: %',
            register_onboarding_config.anilist_media_ids;
    END IF;
    -- 정규형으로 접어 저장한다 — 여분 키를 그대로 두면 읽는 쪽이 계약 밖 필드에 의존하게 된다.
    -- 순서는 (시즌, 미디어 id) 오름차순이다: 같은 시즌의 항목 순서가 입력 순서에 매달리면 재등록마다
    -- 저장 바이트가 흔들리고, 파이프라인의 「먼저 만난 항목」 규칙(엔트리 공유·타이틀 원천)이 그때그때
    -- 갈린다.
    SELECT jsonb_agg(jsonb_build_object('season', (e->>'season')::int,
                                        'media_id', (e->>'media_id')::int)
                     ORDER BY (e->>'season')::int, (e->>'media_id')::int)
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
    IF clean_music NOT IN ('none', 'wiki_catalog', 'manual', 'episode_infobox') THEN
        RAISE EXCEPTION '삽입곡 원천 어휘 밖 값(none|wiki_catalog|manual|episode_infobox): %', clean_music;
    END IF;
    IF clean_music = 'none'
       AND 'music-releases' = ANY(register_onboarding_config.block_selection) THEN
        -- 원천 없는 작품이 이 블록을 고르면 잡은 완주하면서 그 블록만 빈 채로 남는다(조용한 0).
        RAISE EXCEPTION '삽입곡 블록을 골랐으나 곡 목록 원천 선언이 없다(music_source = none)';
    END IF;

    INSERT INTO onboarding_config (
        anime_id, wiki_entrypoint, block_selection, source_toggles,
        anilist_media_ids, tmdb_series_id, music_source, actor_name, updated_at)
    VALUES (
        register_onboarding_config.anime_id, clean_host,
        register_onboarding_config.block_selection, clean_tog,
        clean_ids, register_onboarding_config.tmdb_series_id,
        clean_music, btrim(register_onboarding_config.actor_name), now_ts)
    ON CONFLICT ON CONSTRAINT onboarding_config_pkey DO UPDATE
        SET wiki_entrypoint    = EXCLUDED.wiki_entrypoint,
            block_selection    = EXCLUDED.block_selection,
            source_toggles     = EXCLUDED.source_toggles,
            anilist_media_ids  = EXCLUDED.anilist_media_ids,
            tmdb_series_id     = EXCLUDED.tmdb_series_id,
            music_source       = EXCLUDED.music_source,
            actor_name         = EXCLUDED.actor_name,
            -- 재등록이 곧 철회 해제다(별도 복원 표면 없음). 스탬프를 지우는 것은 이력 소실이
            -- 아니다 — 등록은 현재 상태를 적는 자리고, 물렀다 다시 올린 사실은 명령·감사 채널이
            -- 나른다.
            withdrawn_at       = NULL,
            withdrawn_by       = NULL,
            withdraw_reason    = NULL,
            -- 기본값은 INSERT에만 걸린다 — 명시하지 않으면 재등록 시각이 첫 등록에 머문다.
            updated_at         = now_ts;
    RETURN true;
END;
$$;
