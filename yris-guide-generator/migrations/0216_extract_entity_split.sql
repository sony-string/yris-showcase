-- 0216 · extract 소유 · 회차 기준 나누기 규칙(FDH-355 SPEC-split)
--
-- 한 이름을 두 사람이 쓸 때(리제로 「Satella」 — 1기 앞부분은 에밀리아의 가명, 뒤는 질투의 마녀) 기준 회차부터
-- 나눌 엔티티의 이름으로 민팅되는 사실을 새 인물로 보낸다. 묶기 간선은 회차가 없는 그대로 두고, 추출의 민팅
-- 한 곳만 이 표를 읽는다(그 회차 이상이면 나눌 엔티티의 이름·슬러그 키가 새 인물로 간다).
--
-- 새 인물 `split_entity_id`는 소화기가 `<나눌 엔티티>~<기준 회차>`로 만든다(슬러그에 `~`가 나오지 않아 민팅
-- 키와 겹치지 않는다). 한 엔티티에 규칙은 하나다 — 바꾸려면 해제 뒤 다시 나눈다. 쓰는 것은 소화기뿐이다.

CREATE TABLE IF NOT EXISTS entity_split (
    anime_id         BIGINT NOT NULL,
    entity_id        TEXT PRIMARY KEY REFERENCES entity (entity_id),        -- 나눌 엔티티
    from_episode     INTEGER NOT NULL,                                      -- 기준 회차(이 회차부터 새 인물)
    split_entity_id  TEXT NOT NULL REFERENCES entity (entity_id),           -- 새 인물
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT entity_split_from_episode_ck CHECK (from_episode >= 2),     -- 1화면 앞에 남는 회차가 없다
    CONSTRAINT entity_split_distinct_ck CHECK (split_entity_id <> entity_id),
    CONSTRAINT entity_split_namespace_ck CHECK (
        split_part(entity_id, ':', 1) = anime_id::text
        AND split_part(split_entity_id, ':', 1) = anime_id::text
    ),
    CONSTRAINT entity_split_target_uq UNIQUE (split_entity_id)
);

CREATE INDEX IF NOT EXISTS entity_split_anime_idx ON entity_split (anime_id);
