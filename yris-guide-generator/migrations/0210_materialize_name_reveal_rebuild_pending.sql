-- 0210 · materialize 소유 · 공개 회차 다시 만들 뷰 기록 `name_reveal_rebuild_pending`
--
-- 어드민이 이름의 공개 회차를 저장하면, 그 이름의 가림이 바뀌는 뷰를 뷰별로 여기 남긴다. 다음 증분·온보딩 잡이
-- 원어 조립 후보에 이 기록의 뷰를 더해 입력 지문 비교로 거르고(사실 교정 기록과 같은 자리), 번역 판별은 한국어
-- 행이 있는 뷰에 「새로 가릴 한국어 표기가 게시본에 남았는가」를 더 본다. 잡이 그 뷰를 같음으로 판정하거나 다시
-- 쓰면 그 잡이 읽은 행만 정리한다 — 읽은 뒤 다시 저장된 행은 남는다.
--
-- 정리는 지우기 또는 붙들기다. 대표 판이 사람 수정본이고 글자 일치 행이면, 잡은 새 판을 이력에만 쌓을 뿐 대표
-- 판의 이름을 고치지 못한다 — 그 행은 지우지 않고 「사람 확인 대기」로 붙든다(그때의 대표 판 번호를 남긴다).
-- 붙든 행은 반영 대기가 아니다: 잡의 후보·다시 만들어질 뷰 수에 들지 않고(비용 0), 어드민 표면에만 드러난다.
-- 같은 (뷰, 이름)에 새 저장이나 잡 끝 대조 기록이 오면 업서트가 붙듦을 풀어 다시 반영 대기가 된다. 대표 판이
-- 붙든 판에서 바뀌면(어드민의 재교정·판 선택) 표시가 꺼지고, 다음 잡의 계획이 그 행을 지운다.
--
-- 행은 (뷰, 이름) 하나다. 사실만 반영 잡의 기록 교체(`view_rebuild_pending` 작품 단위 다시 쓰기)는 이 표를
-- 건드리지 않는다.
--
--   direction             mask = 이 뷰에서 그 이름의 가림이 새로 생긴다(늦춤) · unmask = 풀린다(앞당김)
--   baseline_reveal_start 이 행이 처음 생길 때의 공개 회차(NULL = 끝까지 가림). 같은 이름을 다시 저장해도 뷰마다
--                         이 값을 지키고, 새 값과 이 값의 가림 상태가 같아져도 행을 지우지 않고 글자 일치 거짓으로
--                         남긴다(행을 정리하는 것은 잡뿐이다)
--   surface_hit           그 뷰 판에 그 이름 표기가 실제로 있는가(늦춤 = 본문 글자 일치, 앞당김 = 가림 기록 겹침).
--                         다시 만들어질 뷰 표시·수는 이 값이 참인 반영 대기 행만 센다
--   change_id             이 행을 마지막으로 쓴 공개 회차 변경 기록(외래 키 없음 — 기록은 지우지 않는다)
--   held_version          사람 확인 대기로 붙든 대표 판 번호(사람 수정본). NULL = 반영 대기
--   held_at               붙든 시각 — 붙든 판 번호와 함께 서거나 함께 빈다

CREATE TABLE IF NOT EXISTS name_reveal_rebuild_pending (
    anime_id              BIGINT      NOT NULL,
    boundary_n            INTEGER     NOT NULL,
    lang                  TEXT        NOT NULL CHECK (lang IN ('en', 'ko')),
    block_type            TEXT        NOT NULL,
    name_key              TEXT        NOT NULL,
    direction             TEXT        NOT NULL CHECK (direction IN ('mask', 'unmask')),
    baseline_reveal_start INTEGER,
    surface_hit           BOOLEAN     NOT NULL,
    change_id             BIGINT      NOT NULL,
    recorded_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    held_version          INTEGER,
    held_at               TIMESTAMPTZ,
    PRIMARY KEY (anime_id, boundary_n, lang, block_type, name_key)
);

-- 붙듦 두 열 이전에 이 파일을 적용한 DB도 같은 모양이 되게 한다(재적용 안전).
ALTER TABLE name_reveal_rebuild_pending
    ADD COLUMN IF NOT EXISTS held_version INTEGER,
    ADD COLUMN IF NOT EXISTS held_at      TIMESTAMPTZ;

DO $$ BEGIN
    ALTER TABLE name_reveal_rebuild_pending ADD CONSTRAINT name_reveal_rebuild_pending_held_ck CHECK (
        (held_version IS NULL) = (held_at IS NULL)
    );
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

CREATE INDEX IF NOT EXISTS name_reveal_rebuild_pending_name_idx
    ON name_reveal_rebuild_pending (anime_id, name_key);

COMMENT ON TABLE name_reveal_rebuild_pending IS
    '공개 회차 저장이 가림을 바꾸는 뷰(뷰·이름 1행) — 다음 증분 잡의 재생성 대상 원천, 사람 수정본 대표면 사람 확인 대기로 붙든다';
