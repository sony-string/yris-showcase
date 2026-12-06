-- 0130: map_subtitle_file — 어드민이 자막 파일 주소를 회차에 직접 매단다.
--
-- 종전 교정(`mapping_correct`)은 **소스가 이미 나열한 파일의 회차 번호만** 고칠 수 있었다. 소화기가
-- 확정 전에 그 파일이 소스 목록에 실재하는지 확인하고, 어댑터도 목록에서 받은 주소로만 자막을
-- 가져오기 때문이다. 그래서 소스 목록에 안 잡히는 파일(엔트리 자체를 못 찾았거나, 파일명이
-- 파서·검색에 안 걸리는 경우)은 사람이 주소를 알고 있어도 붙일 방법이 없었다 — 그 회차는 영영
-- 무자막 폴백이거나 부재 확정 대상이 된다.
--
-- 그래서 주소를 직접 받는 축을 연다. 목록 조회를 거치지 않으므로 소스가 그 파일을 아는지와 무관하고,
-- 매핑 행에 주소가 함께 남아 어댑터가 그 주소로 바로 가져온다.
--
-- 형태는 **즉시 쓰기**다(명령 큐 경유 아님 — 곡 등재·수기 사전과 같은 계열): 소화할 파급이 없고
-- 다음 잡이 그 회차를 다시 태울 때 자막이 붙어 있으면 된다.

-- ── 매핑 행에 파일 주소 자리 ──────────────────────────────────────────
-- 소스가 나열한 매핑에는 주소가 없다(어댑터가 목록에서 그때그때 받는다). 이 열은 **사람이 직접
-- 매단 주소**만 채운다 — NULL이면 종전대로 목록 경유다.
ALTER TABLE episode_source_mapping ADD COLUMN IF NOT EXISTS file_url TEXT;
ALTER TABLE episode_source_mapping DROP CONSTRAINT IF EXISTS episode_source_mapping_file_url_ck;
ALTER TABLE episode_source_mapping ADD CONSTRAINT episode_source_mapping_file_url_ck
    CHECK (file_url IS NULL OR file_url ~ '^https://');

-- ══════════════════════════════════════════════════════════════════════
-- 계약 — 자막 파일 주소 직접 매핑
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE FUNCTION contract.map_subtitle_file(
    anime_id BIGINT,
    episode_ordinal INT,
    file_url TEXT,
    source_key TEXT DEFAULT NULL,
    actor_name TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
-- 파라미터 이름이 열 이름과 겹친다(anime_id·episode_ordinal·file_url·source_key). ON CONFLICT
-- 목록은 한정 표기를 못 받으므로 충돌 해소를 열 쪽으로 고정하고, 파라미터는 전부 한정해 쓴다.
#variable_conflict use_column
DECLARE
    ws       TEXT := E' \t\n\r\f\v 　';
    clean_url TEXT;
    clean_key TEXT;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(매핑자 감사)';
    END IF;

    clean_url := btrim(COALESCE(map_subtitle_file.file_url, ''), ws);
    IF clean_url = '' THEN
        RAISE EXCEPTION '자막 파일 주소가 비었다(계약 검증)';
    END IF;
    -- 스킴을 강제한다 — 어댑터가 이 값을 그대로 가져오기 때문에, 상대 경로나 파일명이 들어오면
    -- 조회가 실패하는데 매핑 행은 「해결됨」으로 남는다(어드민은 붙은 줄 안다).
    IF clean_url !~ '^https://' THEN
        RAISE EXCEPTION '자막 파일 주소는 https 절대 주소다: %', clean_url;
    END IF;

    -- 회차는 **방영 축에 있어야** 한다. 축 밖 회차에 매달면 그 주소는 어느 잡도 읽지 않는다.
    IF NOT EXISTS (
        SELECT 1 FROM episode_axis ea
         WHERE ea.anime_id = map_subtitle_file.anime_id
           AND ea.episode_ordinal = map_subtitle_file.episode_ordinal
    ) THEN
        RAISE EXCEPTION '축에 없는 회차다: %', map_subtitle_file.episode_ordinal;
    END IF;

    -- 소스측 식별자는 선택이다(사람이 파일명을 모를 수 있다). 없으면 주소 자체를 키로 쓴다 —
    -- 키가 비면 같은 회차의 재매핑이 행을 갈아 끼우지 못하고 매번 새 행이 쌓인다.
    clean_key := NULLIF(btrim(COALESCE(map_subtitle_file.source_key, ''), ws), '');
    IF clean_key IS NULL THEN
        clean_key := clean_url;
    END IF;

    -- 함수 파라미터와 열 이름이 겹쳐 ON CONFLICT 목록이 모호해진다 — 별칭으로 가른다.
    INSERT INTO episode_source_mapping AS m (
        anime_id, source_id, source_key, episode_ordinal,
        provenance, provenance_revision, marker, file_url
    )
    VALUES (
        map_subtitle_file.anime_id, 'subs', clean_key, map_subtitle_file.episode_ordinal,
        'manual', 'manual', NULL, clean_url
    )
    ON CONFLICT (anime_id, source_id, source_key) DO UPDATE SET
        episode_ordinal = EXCLUDED.episode_ordinal,
        provenance = EXCLUDED.provenance,
        provenance_revision = EXCLUDED.provenance_revision,
        marker = NULL,                    -- 사람이 매달았으니 미해소 표식은 걷힌다.
        file_url = EXCLUDED.file_url;

    -- 그 회차의 **미확정** 부재 후보는 더 이상 참이 아니다(자막이 붙었다 — 교정 소화기와 같은
    -- 규율). 사람이 이미 「자막 없음」으로 확정한 행은 건드리지 않는다 — 그 판정을 뒤집는 것은
    -- 이 계약의 몫이 아니고, 남겨 두면 두 판정이 충돌한 사실이 화면에 보인다.
    DELETE FROM subtitle_absence_issue
     WHERE anime_id = map_subtitle_file.anime_id
       AND episode_ordinal = map_subtitle_file.episode_ordinal
       AND is_confirmed = FALSE;

    RETURN TRUE;
END;
$$;

-- ── 읽기 표면 — 사람이 매단 주소가 매핑 뷰에 보이게(전문 교체) ──────────
-- 종전 정의의 두 갈래(확정 매핑 · 미해소 이슈)를 그대로 두고, 확정 갈래에 **사람이 매단 주소**만
-- 더한다. 종전에는 확정 갈래의 주소가 항상 NULL이라 어드민이 「이 회차에 무엇이 붙어 있나」를
-- 볼 수 없었다. 상태·채널 어휘는 그대로다.
CREATE OR REPLACE VIEW contract.v_subtitle_mapping AS
 SELECT esm.anime_id,
    esm.source_id AS source,
    split_part(esm.source_key, chr(31), 1) AS entry,
    split_part(esm.source_key, chr(31), 2) AS file,
    esm.episode_ordinal,
    -- 상태 어휘는 넓히지 않는다(auto_mapped|review_required 2종 유지) — 자동인지 수기인지는
    -- 바로 아래 채널 열이 이미 담고 있고, 어휘를 늘리면 소비자 분기가 두 곳으로 갈린다.
    'auto_mapped'::text AS mapping_state,
    esm.provenance AS correction_channel,
    NULL::jsonb AS parser_candidates,
    sse.entry_url,
    esm.file_url,
    'mapping_correct'::text AS command_type
   FROM episode_source_mapping esm
     LEFT JOIN subtitle_source_entry sse ON sse.anime_id = esm.anime_id
       AND sse.source = esm.source_id
       AND sse.entry = split_part(esm.source_key, chr(31), 1)
  WHERE esm.source_id = 'subs'::text AND esm.episode_ordinal IS NOT NULL
UNION ALL
 SELECT smi.anime_id,
    smi.source,
    smi.entry,
    smi.file,
    NULL::integer AS episode_ordinal,
    'review_required'::text AS mapping_state,
    NULL::text AS correction_channel,
    smi.parser_candidates,
    smi.entry_url,
    smi.file_url,
    'mapping_correct'::text AS command_type
   FROM subtitle_mapping_issue smi
  WHERE smi.is_resolved = false;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 계약 스키마만(raw 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION contract.map_subtitle_file(BIGINT, INT, TEXT, TEXT, TEXT)
            TO yris_admin_api;
        GRANT SELECT ON contract.v_subtitle_mapping TO yris_admin_api;
    END IF;
END $$;
