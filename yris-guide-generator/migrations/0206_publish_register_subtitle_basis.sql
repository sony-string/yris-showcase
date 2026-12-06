-- 0206: 등록 계약이 회차 지정(subtitle_basis)을 받는다 — 표면은 0205 두 칸의 쓰기·읽기 통로. 자막 보충을
-- 켠 작품이 자막 수집을 끄는 등록은 거부한다.
--
-- 인자는 0188과 같은 이유로 **맨 뒤에, DEFAULT NULL로** 붙인다. 어드민 서버의 위치 인자 호출(8개)이 그대로
-- 이 정의로 해소되고, 새 인자는 NULL = 저장값 유지가 된다. 인자는 객체 하나다({"ordinals", "from"}): 칸마다
-- 인자를 두면 NULL이 「유지」라서 「N화 이후」를 지울(from = null) 방법이 없다.
--
-- 시그니처가 바뀌므로 옛 9개 인자 시그니처를 먼저 떨어뜨린다 — 공존하면 9개 이하 인자 호출이 「어느 함수인지
-- 모호」로 실패한다(어드민 등록 전면 정지). DROP은 권한도 지우므로 아래에서 새 시그니처로 다시 부여한다.
--
-- 본문은 0188 정의 그대로에 자막 보충 × 자막 수집 검사, 회차 지정 검증·정규화, 저장 두 자리(INSERT 값·재등록
-- UPDATE)를 더한 전문 교체다. 읽기 뷰는 두 열을 맨 끝에 붙인다.

DROP FUNCTION IF EXISTS contract.register_onboarding_config(
    BIGINT, TEXT, TEXT[], JSONB, BIGINT, JSONB, TEXT, TEXT, BOOLEAN);

CREATE OR REPLACE FUNCTION contract.register_onboarding_config(
    anime_id BIGINT,
    wiki_entrypoint TEXT,
    block_selection TEXT[],
    anilist_media_ids JSONB,
    tmdb_series_id BIGINT DEFAULT NULL,
    source_toggles JSONB DEFAULT NULL,
    music_source TEXT DEFAULT 'none',
    actor_name TEXT DEFAULT NULL,
    use_subtitle BOOLEAN DEFAULT NULL,
    subtitle_basis JSONB DEFAULT NULL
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
    stored_subtitle BOOLEAN;
    clean_ordinals  INT[] := '{}';
    clean_from      INT;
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

    -- ── 자막 보충 × 자막 수집 ─────────────────────────────────────
    -- 자막으로 줄거리를 만들 작품이 자막 수집을 끄면 그 회차들이 빈 채로 남는다. 판정은 **저장될 값**으로
    -- 한다: 자막 보충은 생략이면 저장값이고(아래 COALESCE와 같은 규칙), 소스 토글은 매 호출 전량 교체다.
    -- 토글 키가 없으면 자막 수집은 켜짐이다(잡 조립의 어댑터 기본과 같다).
    SELECT oc.use_subtitle INTO stored_subtitle
      FROM onboarding_config oc
     WHERE oc.anime_id = register_onboarding_config.anime_id;
    IF COALESCE(register_onboarding_config.use_subtitle, stored_subtitle, false)
       AND clean_tog -> 'subs' = 'false'::jsonb THEN
        RAISE EXCEPTION '자막으로 줄거리를 만드는 작품(use_subtitle)은 자막 수집(subs)을 끌 수 없다';
    END IF;

    -- ── 회차 지정(자막으로 줄거리를 만들 회차) ─────────────────────
    -- 형태 = {"ordinals": [통산 회차, ...], "from": 통산 회차 | null}. 두 키 모두 있어야 한다 — 객체가 두 칸을
    -- 통째로 바꾸므로 키가 빠지면 그 칸이 「유지」인지 「지움」인지 가를 수 없다. 생략(NULL)은 두 칸 다 유지다.
    IF register_onboarding_config.subtitle_basis IS NOT NULL THEN
        -- 객체인지 먼저 따로 본다 — 배열·스칼라에 키 목록을 물으면 P0001이 아닌 오류가 나서, 어드민이
        -- 「거부」가 아니라 「장애」로 받는다.
        IF jsonb_typeof(register_onboarding_config.subtitle_basis) <> 'object' THEN
            RAISE EXCEPTION '회차 지정 형태 위반(= {"ordinals": [1 이상 정수, ...], "from": 1 이상 정수 | null}): %',
                register_onboarding_config.subtitle_basis;
        END IF;
        IF (SELECT array_agg(k ORDER BY k)
              FROM jsonb_object_keys(register_onboarding_config.subtitle_basis) AS k)
           IS DISTINCT FROM ARRAY['from', 'ordinals']
           OR jsonb_typeof(register_onboarding_config.subtitle_basis -> 'ordinals') <> 'array'
           OR NOT (jsonb_typeof(register_onboarding_config.subtitle_basis -> 'from') = 'null'
                   OR jsonb_path_exists(
                          register_onboarding_config.subtitle_basis,
                          '$.from ? (@.type() == "number" && @ >= 1 && @ <= 2147483647
                                     && @.floor() == @)'))
        THEN
            RAISE EXCEPTION '회차 지정 형태 위반(= {"ordinals": [1 이상 정수, ...], "from": 1 이상 정수 | null}): %',
                register_onboarding_config.subtitle_basis;
        END IF;
        n_total := jsonb_array_length(register_onboarding_config.subtitle_basis -> 'ordinals');
        n_valid := jsonb_array_length(jsonb_path_query_array(
            register_onboarding_config.subtitle_basis -> 'ordinals',
            '$[*] ? (@.type() == "number" && @ >= 1 && @ <= 2147483647 && @.floor() == @)'));
        IF n_valid <> n_total THEN
            RAISE EXCEPTION '회차 지정 형태 위반(= {"ordinals": [1 이상 정수, ...], "from": 1 이상 정수 | null}): %',
                register_onboarding_config.subtitle_basis;
        END IF;
        -- 오름차순·중복 없음으로 접는다 — 같은 지정이 입력 순서에 따라 다른 바이트로 저장되지 않게.
        clean_ordinals := ARRAY(
            SELECT DISTINCT e::numeric::int
              FROM jsonb_array_elements_text(register_onboarding_config.subtitle_basis -> 'ordinals') AS e
             ORDER BY 1);
        clean_from := (register_onboarding_config.subtitle_basis ->> 'from')::numeric::int;
    END IF;

    INSERT INTO onboarding_config (
        anime_id, wiki_entrypoint, block_selection, source_toggles,
        anilist_media_ids, tmdb_series_id, music_source, actor_name, use_subtitle,
        subtitle_basis_ordinals, subtitle_basis_from, updated_at)
    VALUES (
        register_onboarding_config.anime_id, clean_host,
        register_onboarding_config.block_selection, clean_tog,
        clean_ids, register_onboarding_config.tmdb_series_id,
        clean_music, btrim(register_onboarding_config.actor_name),
        COALESCE(register_onboarding_config.use_subtitle, false),
        clean_ordinals, clean_from, now_ts)
    ON CONFLICT ON CONSTRAINT onboarding_config_pkey DO UPDATE
        SET wiki_entrypoint    = EXCLUDED.wiki_entrypoint,
            block_selection    = EXCLUDED.block_selection,
            source_toggles     = EXCLUDED.source_toggles,
            anilist_media_ids  = EXCLUDED.anilist_media_ids,
            tmdb_series_id     = EXCLUDED.tmdb_series_id,
            music_source       = EXCLUDED.music_source,
            actor_name         = EXCLUDED.actor_name,
            -- 생략(NULL)은 저장값 유지다. 이 함수는 매 호출 전 항목을 덮어쓰는데, 이 인자를 모르는
            -- 호출자(지금의 어드민 폼)가 재등록할 때마다 켜 둔 자막 사용이 꺼지면 그 작품의 자막 원천
            -- 회차가 조용히 위키 원천 취급으로 돌아간다. EXCLUDED에는 이미 false로 접힌 값이 들어 있어
            -- 「생략」과 「끔」을 가를 수 없으므로 인자를 직접 본다.
            use_subtitle       = COALESCE(register_onboarding_config.use_subtitle,
                                          onboarding_config.use_subtitle),
            -- 회차 지정도 생략은 유지다. 객체를 받으면 두 칸을 함께 바꾼다 — 칸마다 따로 유지하면
            -- 「N화 이후」를 지우는(from = null) 요청이 「유지」와 갈리지 않는다.
            subtitle_basis_ordinals = CASE WHEN register_onboarding_config.subtitle_basis IS NULL
                                           THEN onboarding_config.subtitle_basis_ordinals
                                           ELSE EXCLUDED.subtitle_basis_ordinals END,
            subtitle_basis_from     = CASE WHEN register_onboarding_config.subtitle_basis IS NULL
                                           THEN onboarding_config.subtitle_basis_from
                                           ELSE EXCLUDED.subtitle_basis_from END,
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

-- 새 시그니처는 새 함수 객체라 PG 기본값대로 PUBLIC 실행이 붙는다. 0184가 계약 함수 전부에서 거둔 PUBLIC
-- 실행을 이 함수만 되살리면 `contract` USAGE만 받은 읽기 전용 계정(챗봇)이 등록을 쓸 수 있으므로 바로
-- 거둔다. role 존재와 관계없이 적용하고, 어드민은 아래 개별 부여와 0136 기본 권한으로 그대로 부른다.
REVOKE EXECUTE ON FUNCTION contract.register_onboarding_config(
    BIGINT, TEXT, TEXT[], JSONB, BIGINT, JSONB, TEXT, TEXT, BOOLEAN, JSONB) FROM PUBLIC;

DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION contract.register_onboarding_config(
            BIGINT, TEXT, TEXT[], JSONB, BIGINT, JSONB, TEXT, TEXT, BOOLEAN, JSONB) TO yris_admin_api;
    END IF;
END $$;

-- 읽기 표면 — 0188 정의 그대로에 지정 두 칸을 끝에 붙인다. 등록은 전체 덮어쓰기라 폼이 프리필할 현재 값을
-- 읽을 자리가 있어야 한다(없으면 폼이 지정을 모른 채 저장해 사람이 고른 회차가 사라진다).
CREATE OR REPLACE VIEW contract.v_onboarding_registration AS
SELECT
    oc.anime_id,
    oc.wiki_entrypoint,
    oc.block_selection,
    oc.source_toggles,
    oc.anilist_media_ids,
    oc.tmdb_series_id,
    oc.music_source,
    oc.actor_name,                          -- 이 설정을 마지막으로 쓴 사람(등록·재등록자)
    oc.updated_at,
    (oc.withdrawn_at IS NOT NULL) AS is_withdrawn,   -- 산출값 — 재등록이 스탬프를 지우면 자동 해소
    oc.withdrawn_at,
    oc.withdrawn_by,                        -- 철회자(어드민 이름)
    oc.withdraw_reason,
    oc.use_subtitle,                        -- 작품 단위 자막 사용(켜진 작품만 회차별 원천 판정)
    oc.subtitle_basis_ordinals,             -- 자막으로 정한 회차(통산, 오름차순)
    oc.subtitle_basis_from                  -- 「N화 이후」 시작점(NULL = 없음)
FROM onboarding_config oc;
