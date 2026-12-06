-- 0115 · publish 소유 · contract 스키마 — 소스 매핑 표면을 매핑 상태 전체로(`v_source_mapping`
-- 신설, `v_source_mapping_queue` 제거)
--
-- 백킹 `episode_source_mapping`(collect 0003·0038·0068 소유)은 건드리지 않는다 — 그 위의 계약 뷰만
-- 갈아 세운다(0043·0069·0093 선례).
--
-- 존재 이유: 이 표면은 미해소분만 담아서, 회차 제목 소스(TMDB 등)가 전부 정상 매핑된 작품에서는
-- 빈 화면이 됐다. 어드민이 답해야 하는 질문은 「이 작품 회차가 소스에 제대로 붙었나」 하나인데,
-- 붙은 매핑을 볼 자리가 계약 어디에도 없어 「붙었다」와 「아직 안 봤다」가 화면에서 같은 모습이었다.
-- 자막 축은 같은 결함을 0093에서 통합 표면으로 이미 고쳤다 — 이 파일은 그 관례를 소스 축에 맞춘다.
--
-- ⚠️ **이름에 queue를 쓰지 않는다.** 대기 목록이 아니라 매핑 상태 전체다 — 해소분이 다수인 것이
--    정상이라, queue로 부르면 정상 매핑 행이 미처리 건수로 집계된다.
-- ⚠️ **갈래는 `mapping_state` 한 축으로만 읽는다**(`is_resolved` 같은 파생 불리언을 병기하지 않는다 —
--    같은 사실을 두 컬럼으로 내면 소비자가 어느 쪽을 보느냐로 화면이 갈린다).
--      auto_mapped     = 회차에 붙었다(보여 줄 사실)
--      review_required = 아직 못 붙였다(= 종전 큐의 모수 그대로)
--    **차단 의미는 `review_required`에만** 붙는다. 값 어휘는 자막 통합 표면과 같다 — 두 매핑 표면을
--    나란히 소비하는 화면이 갈래를 축마다 다른 말로 읽지 않는다.
-- ⚠️ 「누가 붙였나」는 별도 축이라 `correction_channel`(auto|manual)로 따로 낸다. 검수 대상 행은 아직
--    아무도 안 붙였으므로 NULL이다(백킹 기본값 `auto`를 그대로 실으면 파서가 붙인 것처럼 읽힌다).
-- ⚠️ 결합된 통산(`episode_ordinal`)을 싣는다 — 「붙었다」만 알려 주고 어디에 붙었는지를 빼면 해소분
--    행이 확인할 수 없는 사실이 된다(재확정 판단의 유일한 재료다).
-- ⚠️ **자막 축만 모수에서 뺀다**(`source_id <> 'subs'`). 그 축은 소스측 식별이 (엔트리, 파일) 2값
--    이라 이 표면의 `source_key` 1값과 키 형태가 다르고, 확정 명령 유형도 다르며, 자기 표면
--    (`v_subtitle_mapping`)이 이미 전량을 싣는다 — 여기 실으면 같은 행이 두 표면에 뜬다. 술어를
--    `= 'tmdb'`로 좁히지 않는 이유는 반대 방향의 사고다: 키가 1값인 새 소스가 들어오는 순간 그 소스는
--    어느 표면에도 안 뜨는 사서함이 된다(이 표면이 고치고 있는 결함의 형태 그대로다).
-- ⚠️ 소스측 제목·방영일은 실패 당시 소스가 보여 준 스냅샷이다(회차 제목의 정본이 아니다). 해소분에는
--    영속되지 않아 NULL인 것이 정상이고, 그 자리는 작품 메타 표면이 답한다.

-- ══════════════════════════════════════════════════════════════════════
-- v_source_mapping(소비) — 회차 제목 소스 매핑의 상태 전체
-- ══════════════════════════════════════════════════════════════════════
CREATE OR REPLACE VIEW contract.v_source_mapping AS
SELECT
    esm.anime_id,
    esm.source_id                        AS source,             -- 현재 tmdb
    esm.source_key,                                             -- 소스측 식별(확정 명령 target 성분)
    esm.episode_ordinal,                                        -- 결합된 통산(해소분)
    CASE WHEN esm.episode_ordinal IS NULL
         THEN 'review_required'
         ELSE 'auto_mapped'
    END::TEXT                            AS mapping_state,      -- 차단 의미는 review_required에만
    CASE WHEN esm.episode_ordinal IS NULL
         THEN NULL
         ELSE esm.provenance
    END::TEXT                            AS correction_channel, -- auto|manual(미해소는 아무도 안 붙였다)
    esm.marker,                                                 -- fail-loud 사유(해소되면 소멸)
    esm.provenance_revision              AS source_revision,    -- 같은 키의 재수집 판별
    esm.source_title_en,
    esm.source_title_ko,
    esm.source_air_date,
    'source_mapping_correct'::TEXT       AS command_type        -- 자막 축(mapping_correct)과 별개 유형
FROM episode_source_mapping esm
WHERE esm.source_id <> 'subs';                                -- 자막 축은 자기 표면이 전량 싣는다

-- ══════════════════════════════════════════════════════════════════════
-- v_source_mapping_queue 제거 — 모수가 위 표면의 `review_required` 갈래로 흡수됐다
-- ══════════════════════════════════════════════════════════════════════
-- 호환용 잔존을 두지 않는다(0108 선례): 두 표면이 같은 행을 내면 「미처리 건수」가 표면마다 갈린다.
-- 소비처(계약 스토어 접근자·실검수 스냅샷 덤프)는 이 커밋에서 함께 옮겼다.
-- ⚠️ GRANT 정리 문장을 두지 않는다 — 뷰 객체가 사라지면 그 객체에 딸린 권한도 함께 사라진다.
DROP VIEW IF EXISTS contract.v_source_mapping_queue;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 0043·0093과 같은 규율(계약 스키마만, raw 테이블 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_source_mapping TO yris_admin_api;
    END IF;
END $$;
