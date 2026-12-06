-- 0091 · publish 소유 · contract 스키마 — 곡 검수 뷰 + 요약 격리 뷰(읽기 표면 2종)
--
-- 백킹은 전부 타 슬라이스 소유다(`anime_song` = collect 0047 · `anime_song_issue` = collect 0090 ·
-- `reading_summary_isolation` = process 0015·0085). 이 파일은 그 위의 계약 뷰만 등재한다
-- (0043·0060·0072 선례).
--
-- ══════════════════════════════════════════════════════════════════════
-- v_song_review_queue — 곡 검수 표면
-- ══════════════════════════════════════════════════════════════════════
-- 곡의 쓰기 경로(계약 ⑥ 등재·재등재)는 완비인데 읽기 표면이 없어서 편집 가능 범위가 실질 0이었다:
-- 어드민은 수집된 곡도, 그 곡이 몇 화부터 실리는지도, 어느 줄이 해석되지 못했는지도 볼 수 없었다.
-- 이 뷰가 그 세 가지를 한 화면에 낸다.
--
-- ⚠️ **자산 행과 미해석 행을 한 표면에 싣는다.** 어드민이 답해야 할 질문이 하나라서다 — 「이 작품의
--    곡 목록이 맞나」. 표면을 둘로 나누면 미해석 줄은 따로 열어 보는 화면이 되고, 그 화면은 잘
--    안 열린다(수집 실패가 검수 동선 밖에 남던 종전 상태와 같은 자리다).
-- ⚠️ **컬럼은 재등재 호출에 필요한 값을 전부 싣는다**(곡명·종류·가수·범위 원 표기). 편집 수단이
--    기존 등재 계약이므로, 뷰가 그 인자를 다 주지 못하면 어드민은 소스를 따로 열어야 한다.
-- ⚠️ `issue`가 NULL인 행이 자산이고 non-NULL이 미해석 줄이다. 미해석 줄은 회차 좌표가 없다
--    (해석하지 못했거나 축 밖이다) — 그 자리를 숫자로 채우지 않는다.
-- ⚠️ 미해석 줄의 `provenance`는 언제나 `collected`다: 수기 등재는 범위 해석 실패를 적재 시점에
--    거부하므로 사람 입력이 이 갈래로 남는 경로가 없다.

CREATE OR REPLACE VIEW contract.v_song_review_queue AS
SELECT
    s.anime_id,
    s.title,
    s.kind,
    s.artist,
    s.start_ordinal,                       -- 첫 등장 통산(= 06 delta 회차 좌표)
    s.end_ordinal,                         -- 마지막 등장(NULL = 개방 범위·방영 중)
    s.episode_range,                       -- 원 표기 — 파싱 결과와의 대조 축
    s.provenance,                          -- collected|manual(수기 우선 병합의 축)
    NULL::TEXT AS issue                    -- 자산 행 = 미해석 사유 없음
FROM anime_song s
UNION ALL
SELECT
    i.anime_id,
    i.title,
    i.kind,                                -- 소스 원 표기(어휘 밖일 수 있다)
    i.artist,
    NULL::INTEGER AS start_ordinal,        -- 좌표 없음 — 이 줄이 자산이 되지 못한 이유가 그것이다
    NULL::INTEGER AS end_ordinal,
    i.episode_range,
    'collected'::TEXT AS provenance,
    i.reason AS issue
FROM anime_song_issue i;

-- ══════════════════════════════════════════════════════════════════════
-- v_summary_isolation — 요약 폐기 격리(사유 포함)
-- ══════════════════════════════════════════════════════════════════════
-- 격리 행에 폐기 갈래가 생겼는데(0085) 그 표 위에 계약 뷰가 없어서 검수 화면은 갈래를 볼 수 없었다 —
-- 편집 품질 문제(길이 위반)와 스포일러 문제(누출)가 어드민에게 같은 모양으로 도착한다.
--
-- ⚠️ 기록 시각은 싣지 않는다. 요약 서브스테이지가 매 실행 그 작품의 격리 집합을 **권위적으로
--    교체**하므로 모든 행의 시각이 사실상 마지막 실행 시각 하나다 — 정보량이 없는 값을 계약에
--    올리면 소비자가 그것을 격리 발생 시점으로 오독한다.
-- ⚠️ 누출 이름은 진단 축이라 그대로 싣는다(원문이 아니라 이름 목록이다 — 어드민이 무엇을 고쳐야
--    하는지가 이 값에 있다).
CREATE OR REPLACE VIEW contract.v_summary_isolation AS
SELECT
    rsi.anime_id,
    rsi.kind,                              -- season-summary|recap|block-summary
    rsi.unit_id,                           -- 시즌 id / 아크·K화 창 id / 뷰 키
    rsi.boundary_n,                        -- 폐기된 요약의 경계 회차(통산화)
    rsi.reason,                            -- leak|over-length|card-shape(NULL = 사유 스탬프 이전 행)
    rsi.leaked_names
FROM reading_summary_isolation rsi;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 테이블 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_song_review_queue TO yris_admin_api;
        GRANT SELECT ON contract.v_summary_isolation TO yris_admin_api;
    END IF;
END $$;
