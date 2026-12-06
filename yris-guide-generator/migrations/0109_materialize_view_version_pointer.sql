-- 0109 · materialize 소유 · 뷰 버전 축 + 활성 포인터(0016 확장)
--
-- 존재 이유: 물질화가 뷰를 **덮어쓴다**. 재생성이 어드민 명령이 되면서 그 성질이 결함이 됐다 —
-- 블록 재생성은 입력이 그대로여도 새 산출을 내는데, 그 산출이 마음에 들지 않아도 직전 판이 어디에도
-- 남지 않아 되돌릴 수단이 0이다. 사람이 승인해 나가 있던 게시본이 명령 한 번에 사라지는 형태다.
--
-- 그래서 산출을 덮지 않고 **쌓는다**: 뷰 행 하나가 판 하나이고, "지금 유효한 판"은 별도 포인터가
-- 가리킨다. 되돌리기는 그 포인터를 옮기는 일이 된다.
--
-- ══════════════════════════════════════════════════════════════════════
-- 왜 별도 보관 표가 아니라 이 표를 버전 표로 넓히는가
-- ══════════════════════════════════════════════════════════════════════
-- 이 레포엔 같은 문제를 이미 푼 선례가 있다 — delta 2레인(0010)이다. 거기서는 `delta_version`이
-- **모든 판을 담는 표**이고 `delta_active_pointer`가 그중 하나를 가리키며, 읽는 쪽(fold·등재 큐의
-- 첫 등장 회차 집계)이 그 포인터를 조인으로 통과해 활성 체인만 본다. 판이 한 표에 있으므로 같은
-- 사실이 두 군데 있을 수 없다.
--
-- 대안은 「현행 표는 그대로 두고 지난 판만 별도 보관 표에 복사」였다. 그 형태는 기존 뷰·함수를 한
-- 줄도 안 고쳐도 되지만, 활성 판이 보관 표와 현행 표 **양쪽에** 존재하게 된다(되돌리기 = 보관본을
-- 현행 표로 복사). 같은 판이 두 자리에 있으면 둘이 갈리는 순간 어느 쪽이 게시본인지 알 수 없고,
-- 그 순간을 잡아낼 대조도 없다. 판 자체를 복사하지 않는 쪽이 선례이자 안전한 쪽이라 이 길을 택한다.
--
-- delta와 **다른 점 하나**: 여기엔 추가 전용 트리거를 걸지 않는다. delta 행은 확정된 사실이라 불변이
-- 맞지만, 뷰 행은 산출 뒤에도 게시 생애(승인·게시·내림·검역 해제)가 그 행 위에서 계속 돌기 때문이다.
-- 불변으로 못 박으면 승인 한 번마다 판이 하나씩 늘어난다.
--
-- ══════════════════════════════════════════════════════════════════════
-- 열 셋 · 표 하나 · 트리거 셋
-- ══════════════════════════════════════════════════════════════════════
-- `version`               = 그 4튜플 안에서 1부터 오르는 판 번호(불변).
-- `created_at`            = 그 판이 적재된 시각. 기존 행은 NULL이다 — 이 열이 생기기 전에 쓰인 행이
--                           언제 만들어졌는지는 **모르는** 것이고, 마이그레이션 시각으로 채우면
--                           전 작품의 모든 판이 같은 순간에 태어난 것처럼 보인다(0039 선례와 같은 규율).
-- `version_published_at`  = **이 판이** 게시 상태로 마킹된 최초 시각. 기존 `published_at`과 다른 축이다:
--                           그쪽은 재물질화가 새 판으로 **승계**하는 뷰 축 사실("이 뷰의 게시본이
--                           실재한다" — 재생성 구간의 내림 가드가 읽는 값)이고, 이쪽은 승계되지 않는
--                           판 축 사실이다. 되돌리기 대상 자격("과거에 게시를 거친 판만")이 이 값 위에
--                           선다 — 승계되는 값으로 판정하면 한 번도 나간 적 없는 새 판까지 자격을 얻는다.
--
-- 기존 행 백필 = version 1 + 활성 포인터. 판이 하나뿐인 뷰라는 사실 그대로다.

ALTER TABLE materialized_view ADD COLUMN IF NOT EXISTS version INTEGER;
UPDATE materialized_view SET version = 1 WHERE version IS NULL;
ALTER TABLE materialized_view ALTER COLUMN version SET NOT NULL;

-- 기본값을 두지 않는다: 값 없이 들어온 INSERT는 아래 배정 트리거가 다음 번호를 찍는다. 기본값 1을
-- 두면 트리거가 빠진 환경에서 두 번째 판이 1번으로 들어가 첫 판을 기본키 충돌로 밀거나(운이 좋으면)
-- 덮어쓴다(운이 나쁘면 — upsert 경로에서). 번호 배정 주체는 하나여야 한다.
ALTER TABLE materialized_view ALTER COLUMN version DROP DEFAULT;

ALTER TABLE materialized_view DROP CONSTRAINT IF EXISTS materialized_view_version_ck;
ALTER TABLE materialized_view ADD CONSTRAINT materialized_view_version_ck CHECK (version >= 1);

-- 기존 행에 값을 채우지 않으려고 열을 먼저 세우고 기본값을 뒤에 건다(ADD COLUMN ... DEFAULT는
-- 기존 행까지 채운다). 앞으로 들어오는 판만 적재 시각을 갖는다.
ALTER TABLE materialized_view ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ;
ALTER TABLE materialized_view ALTER COLUMN created_at SET DEFAULT now();

ALTER TABLE materialized_view ADD COLUMN IF NOT EXISTS version_published_at TIMESTAMPTZ;

-- 기본키에 판 번호가 합류한다. 4튜플은 이제 "뷰"의 키이고 기본키는 "판"의 키다.
ALTER TABLE materialized_view DROP CONSTRAINT IF EXISTS materialized_view_pkey;
ALTER TABLE materialized_view
    ADD CONSTRAINT materialized_view_pkey
    PRIMARY KEY (anime_id, boundary_n, lang, block_type, version);

-- ── 활성 포인터 — 뷰당 정확히 하나(delta_active_pointer 동형) ──────────
-- 포인터 이동은 판을 고치는 일이 아니다: 판은 그대로 있고 "지금 나가는 것"만 바뀐다. 그래서 되돌리기가
-- 파괴적이지 않고, 되돌린 뒤에도 새 판이 그대로 남는다(다시 앞으로 갈 수 있다).
CREATE TABLE IF NOT EXISTS materialized_view_active (
    anime_id       BIGINT  NOT NULL,
    boundary_n     INTEGER NOT NULL,
    lang           TEXT    NOT NULL,
    block_type     TEXT    NOT NULL,
    active_version INTEGER NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, boundary_n, lang, block_type)
);

-- 백필 — 기존 뷰는 판이 하나뿐이라 그 판이 곧 활성이다.
INSERT INTO materialized_view_active (anime_id, boundary_n, lang, block_type, active_version)
SELECT mv.anime_id, mv.boundary_n, mv.lang, mv.block_type, max(mv.version)
  FROM materialized_view mv
 GROUP BY mv.anime_id, mv.boundary_n, mv.lang, mv.block_type
    ON CONFLICT (anime_id, boundary_n, lang, block_type) DO NOTHING;

-- ══════════════════════════════════════════════════════════════════════
-- 트리거 — 번호 배정·포인터 전진·삭제 추종
-- ══════════════════════════════════════════════════════════════════════
-- 왜 저장소 어댑터가 아니라 여기인가: 뷰 행을 쓰는 경로가 하나가 아니다(물질화 어댑터·마이그레이션·
-- 검수 픽스처). 번호와 포인터를 쓰는 쪽마다 두면 그중 하나가 빠지는 순간 **포인터 없는 판**이 생기고,
-- 그 판은 계약 뷰가 포인터를 통과해 읽으므로 화면에서 통째로 사라진다(적재는 성공, 검수는 0행).
-- 배정과 전진을 표에 붙여 두면 어느 경로로 들어와도 그 상태가 만들어지지 않는다.

CREATE OR REPLACE FUNCTION materialized_view_assign_version() RETURNS trigger AS $$
BEGIN
    IF NEW.version IS NULL THEN
        SELECT COALESCE(max(v.version), 0) + 1 INTO NEW.version
          FROM materialized_view v
         WHERE v.anime_id = NEW.anime_id AND v.boundary_n = NEW.boundary_n
           AND v.lang = NEW.lang AND v.block_type = NEW.block_type;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS materialized_view_version_assign ON materialized_view;
CREATE TRIGGER materialized_view_version_assign
    BEFORE INSERT ON materialized_view
    FOR EACH ROW EXECUTE FUNCTION materialized_view_assign_version();

-- 새 판이 들어오면 포인터가 따라간다 — 단 **앞으로만**. 뒤로 가는 이동은 되돌리기 하나뿐이고 그것은
-- 명시 명령(contract.rollback_view)이 한다. 조건 없이 덮으면 되돌려 둔 뷰에 옛 번호의 판이 하나만
-- 끼어들어도 포인터가 말없이 그쪽으로 끌려간다.
CREATE OR REPLACE FUNCTION materialized_view_advance_pointer() RETURNS trigger AS $$
BEGIN
    INSERT INTO materialized_view_active (
        anime_id, boundary_n, lang, block_type, active_version, updated_at)
    VALUES (NEW.anime_id, NEW.boundary_n, NEW.lang, NEW.block_type, NEW.version, now())
        ON CONFLICT (anime_id, boundary_n, lang, block_type) DO UPDATE
        SET active_version = EXCLUDED.active_version, updated_at = EXCLUDED.updated_at
        WHERE materialized_view_active.active_version < EXCLUDED.active_version;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS materialized_view_pointer_advance ON materialized_view;
CREATE TRIGGER materialized_view_pointer_advance
    AFTER INSERT ON materialized_view
    FOR EACH ROW EXECUTE FUNCTION materialized_view_advance_pointer();

-- 판이 지워지면 포인터도 따라간다. 계약 위반 데이터를 지우는 정리 문장(0051 선례 — 경계 0 이하 뷰)이
-- 실재하므로, 그 경로가 **가리킬 판이 없는 포인터**를 남기면 계약 뷰의 조인이 조용히 0행이 된다.
CREATE OR REPLACE FUNCTION materialized_view_follow_delete() RETURNS trigger AS $$
DECLARE
    remaining INTEGER;
BEGIN
    SELECT max(v.version) INTO remaining
      FROM materialized_view v
     WHERE v.anime_id = OLD.anime_id AND v.boundary_n = OLD.boundary_n
       AND v.lang = OLD.lang AND v.block_type = OLD.block_type;
    IF remaining IS NULL THEN
        DELETE FROM materialized_view_active ap
         WHERE ap.anime_id = OLD.anime_id AND ap.boundary_n = OLD.boundary_n
           AND ap.lang = OLD.lang AND ap.block_type = OLD.block_type;
    ELSE
        UPDATE materialized_view_active ap
           SET active_version = remaining, updated_at = now()
         WHERE ap.anime_id = OLD.anime_id AND ap.boundary_n = OLD.boundary_n
           AND ap.lang = OLD.lang AND ap.block_type = OLD.block_type
           AND ap.active_version = OLD.version;
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS materialized_view_pointer_follow_delete ON materialized_view;
CREATE TRIGGER materialized_view_pointer_follow_delete
    AFTER DELETE ON materialized_view
    FOR EACH ROW EXECUTE FUNCTION materialized_view_follow_delete();

-- 판 목록 조회(뷰 하나의 판 전량, 번호순) — 기본키가 앞 4열로 시작하므로 별도 색인은 두지 않는다.
-- 게시 이력 조회만 술어가 다르다: 되돌리기 자격 판정이 이 열의 non-null을 본다.
CREATE INDEX IF NOT EXISTS idx_materialized_view_published_versions
    ON materialized_view (anime_id, boundary_n, lang, block_type)
    WHERE version_published_at IS NOT NULL;
