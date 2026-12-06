-- 0209 · process 소유 · 공개 회차 변경 기록
--
-- 이름 노출 정책 줄의 공개 회차·근거가 바뀐 일을 줄마다 1행씩 남긴다 — 어드민 저장(`save`, 값이 같아도 고정이면
-- 1행)·자동값 되돌리기(`revert`)·정책 단계가 사람이 고정한 값을 버린 일(`pin_released` — 늘어난 표면에 고정
-- 회차가 이번 계산보다 일러서, 행위자 `pipeline`·잡 번호·늘어난 표기). 공개 회차 NULL = 끝까지 가림.
-- 외래 키를 두지 않고 지우지 않는다 — 정책 줄이 지워져도 그 줄의 기록은 남는다.

CREATE TABLE IF NOT EXISTS name_reveal_change (
    change_id           BIGSERIAL PRIMARY KEY,
    anime_id            BIGINT      NOT NULL,
    name_key            TEXT        NOT NULL,
    group_key           TEXT        NOT NULL,
    change_kind         TEXT        NOT NULL CHECK (change_kind IN ('save', 'revert', 'pin_released')),
    before_reveal_start INT,
    after_reveal_start  INT,
    before_basis        TEXT,
    after_basis         TEXT,
    added_surfaces      TEXT[]      NOT NULL DEFAULT '{}',
    actor_name          TEXT        NOT NULL,
    reason              TEXT,
    job_id              UUID,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- 사람의 변경은 사유가 필수다(고정 풀림은 잡이 남기는 기록이라 사유가 없다).
    CONSTRAINT name_reveal_change_reason_ck CHECK (
        change_kind = 'pin_released' OR (reason IS NOT NULL AND btrim(reason) <> '')
    )
);

CREATE INDEX IF NOT EXISTS name_reveal_change_recent_idx ON name_reveal_change (anime_id, created_at DESC);
CREATE INDEX IF NOT EXISTS name_reveal_change_name_idx ON name_reveal_change (anime_id, name_key, change_id DESC);
