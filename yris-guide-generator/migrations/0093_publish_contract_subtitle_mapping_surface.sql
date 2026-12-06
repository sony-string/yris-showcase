-- 0093 · publish 소유 · contract 스키마 — 자막 매핑 통합 뷰 + 소스 매핑 큐 개정(확정 명령 축 노출)
--
-- 백킹은 전부 타 슬라이스 소유다(`episode_source_mapping` = collect 0003·0038·0068 ·
-- `subtitle_mapping_issue` = subtitle 0020 · `subtitle_source_entry` = subtitle 0075). 이 파일은
-- 그 위의 계약 뷰만 등재한다(0043·0060·0072·0091 선례) — raw DDL 비침범.
--
-- ══════════════════════════════════════════════════════════════════════
-- v_subtitle_mapping — 자막 파일↔회차 매핑 통합 표면
-- ══════════════════════════════════════════════════════════════════════
-- 실검수에서 드러난 자리: **해소된 자막 매핑을 볼 표면이 계약 어디에도 없었다.** `v_mapping_queue`는
-- `subtitle_mapping_issue`의 미해소분만 담고, 자동으로 붙은 매핑(어느 자막 파일이 몇 화인가)은
-- collect 소유 raw 테이블에만 남아 admin-api에 부여된 표면 중 어디에도 나오지 않았다. 그래서
-- 어드민 화면의 「자막 매핑」은 자막이 전부 정상 매핑된 작품에서 빈 화면이 됐고, 그 빈자리를
-- 축이 다른 TMDB 교정 큐가 채웠다(두 큐가 한 화면에 겹친 것이 그 결함의 형태다).
--
-- ⚠️ **이름에 queue를 쓰지 않는다.** 이 표면은 처리 대기 목록이 아니라 **매핑 상태 전체**다 —
--    해소분이 다수고 검수 대상이 소수인 것이 정상이다. queue로 부르면 소비자가 "여기 있는 행 =
--    처리할 일"로 읽어, 정상 매핑 행이 미처리 건수로 집계된다.
-- ⚠️ **해소분과 검수 대상을 한 표면에 싣는다.** 어드민이 답하는 질문이 하나라서다 — 「이 작품 자막이
--    회차에 제대로 붙었나」. 표면을 둘로 나누면 "붙은 것"을 확인하는 화면은 따로 열어 보는 화면이
--    되고, 그 화면은 잘 안 열린다(곡 검수 표면 0091과 같은 판단).
-- ⚠️ **갈래는 `mapping_state` 한 축으로만 읽는다**(`is_resolved` 같은 파생 불리언을 병기하지 않는다).
--    같은 사실을 두 컬럼으로 내면 소비자가 어느 쪽을 보느냐에 따라 화면이 갈린다.
--      auto_mapped     = 회차에 붙었다(보여 줄 사실)
--      review_required = 아직 못 붙였다(= 종전 `v_mapping_queue`의 모수 그대로)
--    **차단 의미는 `review_required`에만** 붙는다 — 붙은 행까지 미처리로 세면 정상 매핑이 경보가 된다.
-- ⚠️ 「누가 붙였나」는 같은 질문이 아니라 별도 축이라 `correction_channel`(auto|manual)로 따로
--    낸다. 한 enum에 섞으면 소비자가 갈래를 셋으로 다뤄야 하고, 어느 값이 「처리할 일」인지가
--    값 목록만 봐서는 안 갈린다. 검수 대상 행은 아직 아무도 안 붙였으므로 NULL이다.
-- ⚠️ **명령 축을 값으로 싣는다**(`command_type`). 자막 축과 TMDB 축은 확정 명령 유형도 target_key
--    형태도 다른데, 화면이 그것을 코드로만 알고 있으면 축을 섞은 화면이 잘못된 유형을 적재한다
--    (적재는 성공하고 소화만 영영 안 되는 형태 — 실검수에서 실제로 났다).
-- ⚠️ **`source_key`라는 이름의 컬럼을 두지 않는다.** 소비 화면이 두 표면을 가르는 판별에 그 필드의
--    존재를 쓰기 때문이다(있으면 TMDB 축). 자막 축의 파일 식별은 `entry`·`file` 두 값이고, 그 둘이
--    곧 확정 명령의 키다 — 내부 조립 키를 한 번 더 실으면 판별이 뒤집힌다.
-- ⚠️ 해소분의 `entry`·`file`은 collect가 적재한 `source_key`를 되가른 값이다. 그 키는 두 값을
--    US(0x1f)로 이어 붙인 것이라(store_bridge) 여기서 같은 구분자로 나눈다 — 파일명·엔트리명에
--    나타날 수 없는 제어문자라 분해가 결정적이다. 소스를 값으로 못 박는 이유가 그것이다: 키 조립
--    규칙이 소스마다 달라서(TMDB는 `s{시즌}e{번호}` 1값) 술어를 「TMDB가 아닌 것」으로 두면 조립
--    규칙이 다른 소스가 들어오는 순간 이 뷰가 엉뚱하게 쪼갠 값을 낸다.
-- ⚠️ 해소분에는 `file_url`이 없다(내려받기 링크는 미해소 항목을 육안 확인하려고 남긴 값이고, 붙은
--    파일에는 그 값이 영속되지 않는다). 엔트리 링크는 `subtitle_source_entry`에서 이어 붙인다 —
--    대응이 아직 없으면 NULL이고 행은 그대로 남는다(0076 부재 큐와 같은 규율).

CREATE OR REPLACE VIEW contract.v_subtitle_mapping AS
SELECT
    esm.anime_id,
    esm.source_id                                       AS source,          -- 현재 subs
    split_part(esm.source_key, chr(31), 1)              AS entry,           -- 소스 엔트리(시즌 폴더)
    split_part(esm.source_key, chr(31), 2)              AS file,            -- 자막 파일명
    esm.episode_ordinal,                                                    -- 결합된 통산(해소분)
    'auto_mapped'::TEXT                                 AS mapping_state,   -- 붙었다(비차단 사실)
    esm.provenance                                      AS correction_channel,  -- auto|manual
    NULL::JSONB                                         AS parser_candidates,  -- 해소분 = 추정 불요
    sse.entry_url,                                                          -- 엔트리 진입 링크
    NULL::TEXT                                          AS file_url,        -- 해소분엔 미영속
    'mapping_correct'::TEXT                             AS command_type     -- 이 행의 확정 명령 축
FROM episode_source_mapping esm
LEFT JOIN subtitle_source_entry sse
       ON sse.anime_id = esm.anime_id
      AND sse.source   = esm.source_id
      AND sse.entry    = split_part(esm.source_key, chr(31), 1)
WHERE esm.source_id = 'subs'                          -- 자막 축만(TMDB는 별개 표면 — 아래 큐)
  AND esm.episode_ordinal IS NOT NULL
UNION ALL
SELECT
    smi.anime_id,
    smi.source,
    smi.entry,
    smi.file,
    NULL::INTEGER                                       AS episode_ordinal, -- 못 붙였다는 것이 이 행이다
    'review_required'::TEXT                             AS mapping_state,   -- 차단 의미는 이 값에만
    NULL::TEXT                                          AS correction_channel,  -- 아직 아무도 안 붙였다
    smi.parser_candidates,                                                  -- 파서 추정 후보(선택 보조)
    smi.entry_url,
    smi.file_url,
    'mapping_correct'::TEXT                             AS command_type
FROM subtitle_mapping_issue smi
WHERE smi.is_resolved = false;                          -- 해소분은 위 갈래가 이미 싣는다(중복 금지)

-- ══════════════════════════════════════════════════════════════════════
-- v_source_mapping_queue 개정 — 확정 명령 축 노출(0069 정의 뒤에 1열 합류)
-- ══════════════════════════════════════════════════════════════════════
-- 이 큐는 자막 매핑 표면과 **축이 다르다**: 백킹도(회차 제목 소스 매핑) 소스측 식별도(`source_key`
-- 1값) 확정 명령도(`source_mapping_correct`) 다르다. 그런데 두 표면을 나란히 소비하는 화면에서
-- 그 차이가 컬럼에 드러나지 않아, 자막 쪽 명령 유형이 이 큐의 행에 적재됐다(소화기가 달라 영영
-- 소화되지 않는다). 명령 축을 값으로 실어 화면이 유형을 추측하지 않게 한다.
-- 기존 컬럼 순서·이름은 유지하고 **뒤에 덧붙인다** — 열 교체는 뷰 재정의가 거부된다(0069 선례).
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
    esm.source_air_date,
    'source_mapping_correct'::TEXT       AS command_type      -- 자막 축(mapping_correct)과 별개 유형
FROM episode_source_mapping esm
WHERE esm.episode_ordinal IS NULL;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 테이블 미부여)
-- ══════════════════════════════════════════════════════════════════════
-- 개정된 큐 뷰는 이름·소유가 그대로라 기존 SELECT 권한이 유지된다(재부여 불요).
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_subtitle_mapping TO yris_admin_api;
    END IF;
END $$;
