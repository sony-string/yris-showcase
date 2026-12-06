-- 0164 · publish(contract) 소유 · v_song_review_queue 개정 — 해소된 미해석 줄은 싣지 않는다
-- (FDH-141 실사용 발견. 백킹 raw는 collect 소유 0047·0090 — 읽기만, DDL 비침범.)
--
-- 존재 이유: 미해석 줄의 화면 목적은 「무엇을 고쳐야 곡이 들어오나」다(0090). 어드민이 그 줄의
-- 곡명으로 register_song을 불러 곡을 세우면 그 물음은 해소되는데, 뷰가 줄을 계속 실으면 같은
-- 곡명이 실패 행과 곡 행으로 **중복 표시**된다(실사용 보고). raw 행을 지우는 해법은 성립하지
-- 않는다 — 미해석 줄의 수명은 마지막 카탈로그 수집이고(권위적 교체, 0090), 위키 원문이 여전히
-- 해석 불가면 다음 재수집이 같은 줄을 다시 만든다. 그래서 해소 판정은 뷰의 몫이다:
-- **같은 (작품, 곡명)의 곡 자산이 서 있는 동안 그 미해석 줄은 검수 대상이 아니다.**
--
-- 진단 표(anime_song_issue)에는 그대로 남는다 — 「카탈로그의 이 줄을 해석하지 못했다」는 소스에
-- 대한 사실이라 자산 등재로 지워지지 않는다(진단은 진단 표에, 0090 규율).
--
-- 곡명 대조가 성립하는 근거: 두 쪽 다 파이썬 str.strip과 같은 공백 집합으로 앞뒤를 턴 값이다 —
-- 미해석 줄은 정규화가(pipeline/collect/music.py `_drop`), 자산은 register_song(0050)·수집
-- 병합이 같은 규칙으로 저장한다.
--
-- 컬럼 목록이 그대로라 CREATE OR REPLACE로 얹는다 — DROP이 없으니 GRANT(0162)도 그대로 산다.

CREATE OR REPLACE VIEW contract.v_song_review_queue AS
SELECT
    md5('song' || chr(31) || s.anime_id::text || chr(31) || s.title) AS row_key,
    s.anime_id,
    s.title,
    s.kind,
    s.artist,
    s.start_ordinal,                       -- 첫 등장 통산(= 06 delta 회차 좌표)
    s.end_ordinal,                         -- 마지막 등장(NULL = 개방 범위·방영 중)
    s.episode_range,                       -- 원 표기 — 파싱 결과와의 대조 축
    s.provenance,                          -- collected|manual(수기 우선 병합의 축)
    NULL::TEXT AS issue,                   -- 자산 행 = 미해석 사유 없음
    s.actor_name,                          -- 수기 등재·교정자(수집분은 NULL)
    k.fold_key AS song_key                 -- 활성 delta의 fold 키 — 물질화 전이면 NULL(0162 ①)
FROM anime_song s
LEFT JOIN LATERAL (
    -- 활성 music-releases delta에서 이 곡명의 fold 키를 찾는다(0162 — 결정론 고정 ORDER/LIMIT).
    SELECT f.fold_key
    FROM delta_active_pointer p
    JOIN delta_version v
      ON v.anime_id = p.anime_id
     AND v.episode_ordinal = p.episode_ordinal
     AND v.block = p.block
     AND v.version = p.active_version
    JOIN delta_fact f ON f.delta_version_id = v.delta_version_id
    WHERE p.anime_id = s.anime_id
      AND p.block = 'music-releases'
      AND f.payload -> 'music' -> 0 ->> 'title' = s.title
    ORDER BY v.episode_ordinal, v.version, f.delta_fact_id
    LIMIT 1
) k ON true
UNION ALL
SELECT
    md5('issue' || chr(31) || i.anime_id::text || chr(31) || i.title
              || chr(31) || i.kind || chr(31) || i.episode_range) AS row_key,
    i.anime_id,
    i.title,
    i.kind,                                -- 소스 원 표기(어휘 밖일 수 있다)
    i.artist,
    NULL::INTEGER AS start_ordinal,        -- 좌표 없음 — 이 줄이 자산이 되지 못한 이유가 그것이다
    NULL::INTEGER AS end_ordinal,
    i.episode_range,
    'collected'::TEXT AS provenance,
    i.reason AS issue,
    NULL::TEXT AS actor_name,              -- 자산이 아니라 미해석 줄이다(등재자가 없다)
    NULL::TEXT AS song_key                 -- 곡이 아니므로 링크 자리도 결합 키도 없다
FROM anime_song_issue i
-- 해소 판정(이 파일의 요지): 같은 (작품, 곡명)의 곡 자산이 서 있으면 이 줄은 이미 처리됐다.
WHERE NOT EXISTS (
    SELECT 1 FROM anime_song s
    WHERE s.anime_id = i.anime_id
      AND s.title = i.title
);
