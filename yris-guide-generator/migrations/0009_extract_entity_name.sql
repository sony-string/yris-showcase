-- 0009_extract_entity_name — entity_name 테이블(소유)..
-- boundary-versioned 표시명(reveal_episode as-of-N) · 가면↔본명 링크(조기 누설 차단).
-- 이름 값은 표시명이지 스포일러 판정 축이 아니다(축 = reveal_episode).

CREATE TABLE IF NOT EXISTS entity_name (
    entity_id       TEXT NOT NULL REFERENCES entity (entity_id),
    display_name    TEXT NOT NULL,
    reveal_episode  INTEGER NOT NULL,            -- 노출 허용 시작 회차(정합 하향 대상 — lower-only)
    is_real_name    BOOLEAN NOT NULL DEFAULT FALSE,  -- 본명 여부(가면↔본명 하향 제외 축)
    mask_of         TEXT REFERENCES entity (entity_id),  -- 본명이 가리는 가면 엔티티(가면↔본명 링크)
    PRIMARY KEY (entity_id, display_name)
);

CREATE INDEX IF NOT EXISTS entity_name_entity_idx ON entity_name (entity_id);
