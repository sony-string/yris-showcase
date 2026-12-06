-- 0088 · publish 소유 · contract 스키마 — 등록 철회 함수 신설 + 등록 함수 전문 교체(철회 해제 합류)
--
-- 백킹 테이블(`onboarding_config` = orchestration 0025·0067·0087 · `pipeline_job` = 0001)은 다른
-- 슬라이스 소유다. 이 파일은 그 위의 계약 함수만 등재한다(0045·0050·0069 선례).
--
-- ══════════════════════════════════════════════════════════════════════
-- contract.withdraw_onboarding_config — 등록의 역방향
-- ══════════════════════════════════════════════════════════════════════
-- 철회가 하는 일은 **표시**뿐이다. 게시본 제거는 게시본 스토어 자격 증명을 쥔 승격 워커가 하고
-- (파이프라인·계약 함수에는 그 자격이 없다 — 억제 정합 패스와 같은 사정), 스테이징 생성물은
-- 보존된다. 그래서 이 함수의 성공은 「이 작품은 철회 상태다」의 확정이지 서빙이 이미 비었다는
-- 뜻이 아니다(그 수렴은 정합 패스가 낸다).
--
-- ⚠️ **미등록 작품의 철회는 명시 거부**다. 없는 등록을 물렀다고 성공을 돌려주면 운영자는 오타로
--    친 작품 번호에 대해서도 「철회했다」는 응답을 받는다(위장 성공 금지 — 계약 표면 공통 규율).
-- ⚠️ **실행 중 잡이 있으면 거부**하고 취소를 먼저 요구한다. 여기서 자동 취소를 발동하지 않는 이유는
--    잡 취소가 별도 판단이기 때문이다: 돌고 있는 잡이 무엇을 쓰고 있는지는 철회 명령이 알 수 없고,
--    철회 한 번이 실행 중 작업을 말없이 죽이면 그 파괴는 운영자가 의도한 범위 밖이다.
-- ⚠️ **재철회는 최초 스탬프를 유지**하고 성공을 돌려준다(멱등). 이 함수의 반환은 「호출이 무언가를
--    바꿨는가」가 아니라 「이 작품이 철회 상태인가」라서, 두 번째 호출을 실패로 돌리면 정합 패스가
--    재수행마다 오류를 받는다. 스탬프를 덮지 않는 것은 「누가 언제 처음 물렀나」가 감사의 값이기
--    때문이다(억제 장부의 재억제 규칙과 같다).
-- ⚠️ 계약 관례상 actor_id는 필수인데 PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를 두지
--    못한다 → 선례대로 DEFAULT NULL + 본문 NOT NULL 강제.
-- ⚠️ SECURITY DEFINER: 어드민 서버에는 raw 테이블 권한이 없다(부패 방지 계층).

CREATE OR REPLACE FUNCTION contract.withdraw_onboarding_config(
    anime_id BIGINT,
    reason TEXT DEFAULT NULL,
    actor_id BIGINT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts       TIMESTAMPTZ := now();
    already_at   TIMESTAMPTZ;
    running_job  UUID;
BEGIN
    IF actor_id IS NULL THEN
        RAISE EXCEPTION 'actor_id는 필수다(철회자 감사)';
    END IF;

    SELECT oc.withdrawn_at INTO already_at
      FROM onboarding_config oc
     WHERE oc.anime_id = withdraw_onboarding_config.anime_id
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '등록되지 않은 작품은 철회할 수 없다: %',
            withdraw_onboarding_config.anime_id;
    END IF;

    -- 잡은 시작 시점 설정을 굳혀 들고 돌기 때문에, 철회 표시만으로는 실행 중 잡이 멈추지 않는다.
    SELECT pj.job_id INTO running_job
      FROM pipeline_job pj
     WHERE pj.anime_id = withdraw_onboarding_config.anime_id
       AND pj.status = 'running'
     LIMIT 1;
    IF running_job IS NOT NULL THEN
        RAISE EXCEPTION '실행 중인 잡이 있다 — 잡 취소 후 철회한다(job_id=%)', running_job;
    END IF;

    IF already_at IS NOT NULL THEN
        RETURN true;  -- 이미 철회 상태 — 최초 스탬프 유지(멱등).
    END IF;

    UPDATE onboarding_config oc
       SET withdrawn_at    = now_ts,
           withdrawn_by    = withdraw_onboarding_config.actor_id,
           withdraw_reason = withdraw_onboarding_config.reason
     WHERE oc.anime_id = withdraw_onboarding_config.anime_id;
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- contract.register_onboarding_config 전문 교체 — 재등록이 철회를 푼다
-- ══════════════════════════════════════════════════════════════════════
-- 0069 정의를 **같은 시그니처로 교체**한다(CREATE OR REPLACE — GRANT 유지). 바뀌는 것은 upsert의
-- UPDATE 분기에 철회 스탬프 초기화가 합류한 것뿐이고, 검증 규칙은 한 줄도 다르지 않다.
--
-- 별도 「철회 해제」 표면을 두지 않는 이유는 재등록이 이미 그 행위이기 때문이다: 등록 = 재등록
-- (전체 덮어쓰기)이라 철회한 작품을 다시 올리는 동작은 등록 함수 재호출 하나로 완결된다. 해제
-- 표면을 따로 두면 「해제만 하고 설정은 옛것 그대로」인 상태가 생기는데, 그 상태가 옳은지는
-- 아무도 판정하지 않는다(철회의 이유가 설정 자체일 수 있다).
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

-- ══════════════════════════════════════════════════════════════════════
-- v_promotion_queue 개정 — 철회된 작품의 뷰 배제
-- ══════════════════════════════════════════════════════════════════════
-- 철회가 게시본을 거두는 것만으로는 되돌리기가 성립하지 않는다: 철회 시점에 `approved`로 남아
-- 있던 뷰(승격 대기 중이던 것·재물질화 승계로 올라온 것)는 다음 승격 패스가 그대로 다시 올린다 —
-- 게시본을 지운 직후 워커 한 바퀴면 원상 복구되는 형태다. 억제(내림)가 큐 술어로 재게시를 막은
-- 것과 **같은 자리**에 철회 술어를 세운다: 큐에 나오지 않는 것이 곧 「다시 올라가지 않는다」다.
--
-- 컬럼 구성은 0023·0080 그대로다(소비자 DTO 불변 — CREATE OR REPLACE의 요건이기도 하다).
-- 억제 술어도 원문 그대로 유지한다(둘은 다른 축이다 — 억제는 뷰 하나, 철회는 작품 전체).
CREATE OR REPLACE VIEW contract.v_promotion_queue AS
SELECT
    mv.anime_id,
    mv.boundary_n,
    mv.lang,
    mv.block_type,
    mv.payload,                              -- 무변환 복사 대상(승격 시점 필터링 없음)
    mv.input_hash,
    mv.approved_at,
    mv.is_succession
FROM materialized_view mv
WHERE mv.status = 'approved'
  AND mv.isolation_marker IS NULL            -- 격리 마커 배제(400KB·물질화 실패·검역 — 이유 불문)
  AND mv.approved_at IS NOT NULL
  AND NOT EXISTS (                           -- 억제 중인 뷰는 재게시 차단(해제는 어드민 명시 명령만)
      SELECT 1 FROM view_suppression vs
       WHERE vs.anime_id = mv.anime_id
         AND vs.boundary_n = mv.boundary_n
         AND vs.lang = mv.lang
         AND vs.block_type = mv.block_type
         AND vs.released_at IS NULL
  )
  AND NOT EXISTS (                           -- 철회된 작품은 뷰 상태와 무관하게 승격 대상이 아니다
      SELECT 1 FROM onboarding_config oc
       WHERE oc.anime_id = mv.anime_id
         AND oc.withdrawn_at IS NOT NULL
  );

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 테이블 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 등록 함수·승격 큐는 이름·시그니처가 그대로라 기존 GRANT가 유지된다(재부여 불요).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.withdraw_onboarding_config(BIGINT, TEXT, BIGINT) TO yris_admin_api;
    END IF;
END $$;
