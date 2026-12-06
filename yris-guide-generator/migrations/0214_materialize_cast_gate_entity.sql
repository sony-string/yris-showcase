-- 0214 · materialize 소유 · cast_gate_entity — 인물별 출연 대조 결과와 정체 신호(FDH-355)
--
-- 작품 단위 관측(`cast_gate_outcome` — 발동·대조율·드롭 목록)은 「왜 이 인물이 화면에 없나」를 작품 축으로만
-- 답한다. 어드민 등장인물 탭은 인물마다 짝·후보·신호를 보여 줘야 해서 대표 인물 엔티티 1행으로 남긴다.
-- 물질화가 끝날 때(`record_cast_observation`) 작품 단위로 지우고 다시 넣는다 — 다시 만든 뷰가 아니라 작품
-- 전체를 기준으로 계산해, 일부 뷰만 다시 만든 잡에서도 신호가 빠지지 않는다.
--
--   cast_match       짝지어진 출연 목록 행의 AniList 캐릭터 번호(NULL = 짝 없음)
--   match_kind       짝의 근거 — real(본명) · alias(별칭) · admin(사람이 지정)
--   candidates       짝이 없을 때 이름이 걸린 출연 목록 행 번호들(동명이인으로 대조 사전에서 빠진 행 포함)
--   unmatched        출연 대조 실패 — 출연 목록이 있는 작품의 짝 없는 확신 인물(「해당 없음」 지정 제외).
--                    게이트가 꺼졌는지와 무관하다
--   dropped          출연 게이트 탈락 — 게이트가 관계도에서 뺀 인물
--   portrait_cast    이 인물에 붙는 초상의 AniList 캐릭터 번호(NULL = 초상 없음)
--   portrait_reveal  그 초상이 붙기 시작하는 회차(경계와 무관하게 계산 — 노드가 서는 경계에만 실제로 붙는다)
--   portrait_gap     초상 못 붙임 — 초상은 연결됐는데 공개 회차를 정할 수 없어 어느 경계에도 안 붙는다

CREATE TABLE IF NOT EXISTS cast_gate_entity (
    anime_id         BIGINT      NOT NULL,
    entity_id        TEXT        NOT NULL,
    cast_match       TEXT,
    match_kind       TEXT,
    candidates       JSONB       NOT NULL DEFAULT '[]',
    unmatched        BOOLEAN     NOT NULL DEFAULT false,
    dropped          BOOLEAN     NOT NULL DEFAULT false,
    portrait_cast    TEXT,
    portrait_reveal  INTEGER,
    portrait_gap     BOOLEAN     NOT NULL DEFAULT false,
    observed_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, entity_id),
    CONSTRAINT cast_gate_entity_match_kind_ck CHECK (
        match_kind IS NULL OR match_kind IN ('real', 'alias', 'admin')
    )
);
