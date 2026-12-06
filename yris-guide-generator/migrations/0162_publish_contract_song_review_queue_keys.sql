-- 0162 · publish(contract) 소유 · v_song_review_queue 개정 — song_key(결합 키)·row_key(식별자 축) 동봉
-- (FDH-141 장부 SD-8 확정 2026-09-01. 백킹 raw는 collect 소유 0047·0090, delta는 extract 소유 0010 — 읽기만, DDL 비침범.)
--
-- 존재 이유: 어드민 삽입곡 검수 화면이 곡 뷰(이 뷰)와 링크 뷰(v_song_link)를 곡 단위로 결합해야
-- 하는데, 결합 키가 계약에 없어 소비자가 곡명→슬러그 재파생을 강요받던 자리(SD-8이 기각한 위험 —
-- 파생 규칙이 계약 밖으로 새고, 곡명 교정 직후 고아 링크가 생긴다).
--
-- ① `song_key` = **활성 물질화 delta(06 music-releases)의 fold 키.** 링크 행(song_link.song_key)과
--    같은 원천이다 — 링크 트랙이 곡 목록을 자산 표가 아니라 활성 delta에서 얻기 때문이다
--    (「링크가 붙는 대상 = 게시되는 곡」, pipeline/store_bridge.py DeltaSongCatalog).
--    ⚠️ **물질화 전 곡은 NULL이다** — 수기 등재 직후·재수집 전 곡은 delta가 아직 없다. 미해석
--    줄(issue 가지)도 NULL이다. 그래서 이 컬럼은 결합 키이지 식별자 축이 아니다.
-- ② `row_key` = NULL 불가 불투명 행 키(md5). 소비자의 읽기 전용 매핑이 식별자 축으로 쓴다.
--    가지 표지 + 백킹 PK 전체를 US(0x1F) 구분자로 이어 해시한다 — 구분자 없는 연결은 서로 다른
--    튜플이 같은 문자열로 접힐 수 있다. FK가 아니고 조인 대상도 아니다.
--
-- **곡명 교정 시 링크 연결 거동(SD-8 동봉 문서화 요청의 응답)**:
--   곡 등재·교정(register_song)은 anime_song에 즉시 반영되지만, delta의 fold 키와 링크 행의
--   song_key는 **다음 증분 잡**(곡 재수집 → 재물질화 → 링크 재매김)이 다시 매긴다. 따라서
--   곡명을 고친 직후에는 ① 새 곡명 행의 song_key가 NULL이고(새 fold 키 미발급) ② 기존 링크
--   행은 옛 fold 키를 그대로 갖는다. 그 창에서 곡·링크 결합이 비어 보이는 것은 의도된 거동이며
--   (화면은 「재수집 대기」로 표기), 잡이 돌면 새 키로 다시 이어진다. 같은 곡명이면(교정이
--   회차·종류만 바꾼 경우) fold 키가 곡명에서 민팅되므로 키가 바뀌지 않고 창도 생기지 않는다.
--
-- 열 추가는 CREATE OR REPLACE로 안 된다(기존 컬럼 순서 보존 요구가 아니라 UNION 두 가지의 열
-- 목록이 함께 바뀐다) — DROP 후 재창조·GRANT 재부여(0126 규율).

DROP VIEW IF EXISTS contract.v_song_review_queue;

CREATE VIEW contract.v_song_review_queue AS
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
    k.fold_key AS song_key                 -- 활성 delta의 fold 키 — 물질화 전이면 NULL(위 ①)
FROM anime_song s
LEFT JOIN LATERAL (
    -- 활성 music-releases delta에서 이 곡명의 fold 키를 찾는다. 곡명→fold 키 민팅이 결정적이라
    -- (mint_topic_key) 어느 활성 사실을 집어도 같은 키다 — ORDER/LIMIT는 결정론 고정용이다.
    -- music 사실은 항목 1개 고정이다(extract array_bounds (1,1)).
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
FROM anime_song_issue i;

-- GRANT — 0033과 같은 규율(contract 스키마만, raw 미GRANT). 재창조 객체라 재부여가 필요하다.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT SELECT ON contract.v_song_review_queue TO yris_admin_api;
    END IF;
END $$;
