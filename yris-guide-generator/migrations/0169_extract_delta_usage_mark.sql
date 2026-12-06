-- 0169_extract_delta_usage_mark — 「새 사실 없이 이번 회차에 쓰인 기존 항목」의 사용 기록(능력표).
--
-- 추출은 새 사실이 있을 때만 delta를 append한다. 그래서 이미 아는 능력이 이번 회차에 또 쓰였는데
-- 새로 적을 것이 없으면 어디에도 「이번 회차에 나왔다」가 남지 않았고, 물질화의 최근 창은 delta가 나온
-- 능력만 담아 그 회차 능력표에 그 회차 능력이 빠졌다(실측: 능력 조각 0건 회차). 사용 기록은 사실이
-- 아니라 표시라 delta 체인(append-only·fold 재료)에 얹지 않고 별도 표에 둔다 — 그 (회차×블록)의
-- 기록은 재추출마다 통째로 교체된다(멱등·옛 보고 잔존 없음).
CREATE TABLE IF NOT EXISTS delta_usage_mark (
    anime_id         BIGINT  NOT NULL,
    episode_ordinal  INTEGER NOT NULL,        -- 통산 회차(코드 스탬프)
    block            TEXT    NOT NULL,        -- 가이드 블록 enum(지금은 능력표만 쓴다)
    fold_key         TEXT    NOT NULL,        -- 이미 민팅된 항목 키(레지스트리 경유)
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, episode_ordinal, block, fold_key),
    CONSTRAINT delta_usage_mark_block_ck CHECK (block IN (
        'episode-summary', 'character-graph', 'season-summary', 'clue-board', 'timeline',
        'music-releases', 'world-memo', 'battle-record', 'deduction-board', 'ability-table'
    ))
);

CREATE INDEX IF NOT EXISTS delta_usage_mark_block_idx
    ON delta_usage_mark (anime_id, block, fold_key, episode_ordinal);
