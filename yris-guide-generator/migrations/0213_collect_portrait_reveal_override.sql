-- 0213 · collect 소유 · portrait_reveal_override — 사람이 정한 초상 공개 회차(FDH-355)
--
-- 초상(`asset_character_image`) 행은 수집이 잡마다 통째로 덮어쓴다(`put_image_asset`). 사람이 정한 값을 그 행에
-- 두면 다음 수집이 지우므로 다른 표에 둔다. 키는 AniList 캐릭터 번호(`asset_character_image.provenance_revision`)다
-- — 행 키(`entity_ref`)는 이름 슬러그라 표기가 바뀌면 바뀐다.
--
--   reveal_from  이 초상이 붙기 시작하는 회차(1 이상). 수집값·이름에서 유도한 회차보다 먼저다
--   hidden       참이면 어느 경계에도 붙지 않는다(reveal_from은 NULL)
--
-- 쓰기는 검수 명령 `portrait_reveal`·`portrait_reveal_clear`의 소화기뿐이다. 물질화가 초상을 붙일 때 이 값을
-- 먼저 읽는다 — 노드가 서지 않는 경계에는 그래도 붙지 않는다(공개 회차는 노드 노출을 넓히지 않는다).

CREATE TABLE IF NOT EXISTS portrait_reveal_override (
    anime_id     BIGINT      NOT NULL,
    cast_id      TEXT        NOT NULL,
    reveal_from  INTEGER,
    hidden       BOOLEAN     NOT NULL DEFAULT false,
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, cast_id),
    CONSTRAINT portrait_reveal_override_cast_ck CHECK (cast_id ~ '^[0-9]+$'),
    CONSTRAINT portrait_reveal_override_value_ck CHECK (
        (hidden AND reveal_from IS NULL) OR (NOT hidden AND reveal_from >= 1)
    )
);
