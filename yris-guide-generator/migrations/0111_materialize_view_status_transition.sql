-- 0111 · materialize 소유 · 뷰 상태 전이 이력(추가 전용) + 포착 트리거
--
-- 존재 이유: 어드민 활동 기록(0100 `v_admin_activity`)의 모수는 **어드민 명령**뿐이다. 그래서
-- 파이프라인이 스스로 옮긴 상태 — 게이트 통과 승격 · 재물질화 draft 강등 · 승계 · 검역 유지 —
-- 는 어디에도 남지 않는다. 뷰 행은 마지막 결과만 말하므로 "언제 왜 이 상태가 됐나"를 물을 자리가
-- 0이었다. 명령이 남는 전이(승인·내림·반려·되돌리기)도 명령 축이라 대상 뷰가 **무엇에서 무엇으로**
-- 갔는지는 말하지 않는다(같은 명령이 0행 전이로 끝나도 명령은 남는다).
--
-- ══════════════════════════════════════════════════════════════════════
-- 왜 코드 지점 계측이 아니라 표에 붙은 트리거인가
-- ══════════════════════════════════════════════════════════════════════
-- 뷰 상태를 옮기는 경로는 하나가 아니다. 계약 함수 두 개(승인·게시·내림·강등·검역 해제를 한 함수가
-- 다섯 갈래로 · 되돌리기), 파이썬 어댑터가 직접 쓰는 UPDATE 두 개(clean 전이 · 승계 적용), 물질화
-- 어댑터의 신판 INSERT, 그리고 마이그레이션·픽스처의 raw 쓰기가 있다. 기록을 지점마다 심으면
-- **그중 하나가 빠지는 순간 그 전이만 이력에서 사라지고**, 사라진 사실은 화면에서 "아무 일도 없었다"와
-- 구분되지 않는다(0109가 판 번호 배정을 표에 붙인 것과 같은 이유 — 쓰는 쪽이 여럿인 사실은 표가 진다).
--
-- 트리거는 반대로 **모르는 경로까지 잡는다**: 원인을 신고하지 않은 전이도 `unattributed`로 남으므로,
-- 이력에 구멍이 나는 대신 "누가 왜인지 모르는 전이가 있다"가 드러난다.
--
-- ══════════════════════════════════════════════════════════════════════
-- 행위 주체·원인은 세션 변수로 받는다
-- ══════════════════════════════════════════════════════════════════════
-- 표는 행만 본다 — 누가 옮겼는지도, 왜 옮겼는지도 행에는 없다. 그래서 쓰는 쪽이 `set_config`로 자기
-- 이름과 원인 코드를 세션에 심고 트리거가 그것을 읽는다(0112가 계약 함수에 그 세 줄을 얹는다).
--   · `yris.actor`  = 옮긴 사람(어드민 이름). 미설정 = `pipeline`(파이프라인 자동 전이의 기본값).
--   · `yris.cause`  = 기계 판독 원인 코드(아래 어휘). 미설정 = `unattributed`.
--   · `yris.reason` = 자유 서식 사유(감사 전용 — 명령 장부와 같은 축).
-- 전부 `set_config(..., true)` = **트랜잭션 스코프**다. 세션 스코프로 심으면 어드민 이름이 커넥션에
-- 남아, 그 뒤 같은 커넥션으로 도는 파이프라인 전이가 그 사람 것으로 귀속된다.
--
-- 원인 코드를 상태 이름에서 역산하지 않는 이유: 같은 착지 상태가 서로 다른 사건에서 온다.
-- `draft → validated`는 파이프라인의 clean 전이일 수도 사람의 검역 해제일 수도 있고, `→ published`는
-- 승격 마킹일 수도 되돌리기일 수도 있다. 역산은 그 둘을 영원히 뭉갠다.

-- ══════════════════════════════════════════════════════════════════════
-- ① view_status_transition — 전이 1건이 행 1개
-- ══════════════════════════════════════════════════════════════════════
-- 4튜플 + 판 번호가 대상 좌표다(판 축이 선 뒤로 전이는 판 위에서 돈다 — 판 번호가 없으면 되돌린 뒤의
-- 전이와 되돌리기 전의 전이가 같은 줄에 섞인다).
--
-- `transition_id`가 순서 축이다: 한 트랜잭션 안의 여러 전이는 `now()`가 **전부 같은 값**이라(승인 →
-- 게시를 한 트랜잭션에서 하면 두 행의 시각이 같다) 시각만으로는 무엇이 먼저인지 말할 수 없다.
-- delta 버전 체인(0010)이 같은 이유로 BIGSERIAL을 쓴다.
CREATE TABLE IF NOT EXISTS view_status_transition (
    transition_id BIGSERIAL PRIMARY KEY,
    anime_id      BIGINT  NOT NULL,
    boundary_n    INTEGER NOT NULL,
    lang          TEXT    NOT NULL,
    block_type    TEXT    NOT NULL,
    version       INTEGER NOT NULL,
    -- 신설 행은 NULL이다 — 그 판의 첫 상태에는 전 상태가 없다. 직전 판의 상태를 적으면 판이 다른
    -- 두 사실이 한 행에 섞인다(신판이 무엇에서 왔는지는 판 목록 뷰가 판별로 낸다).
    from_status   TEXT,
    to_status     TEXT    NOT NULL,
    -- 행위자 축은 어드민 이름이다(0096) — 파이프라인 자동 전이는 `pipeline`.
    actor         TEXT    NOT NULL,
    cause         TEXT    NOT NULL,
    reason        TEXT,                                   -- 자유 서식(소화 불가 — 감사 전용)
    occurred_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT view_status_transition_actor_ck CHECK (btrim(actor) <> ''),
    CONSTRAINT view_status_transition_status_ck CHECK (
        to_status IN ('draft', 'validated', 'approved', 'published', 'hidden')
        AND (from_status IS NULL
             OR from_status IN ('draft', 'validated', 'approved', 'published', 'hidden'))),
    -- 원인 어휘(TEXT + CHECK 관행 · 코드 레이어는 `contracts.enums.VIEW_TRANSITION_CAUSES`):
    --   materialize        = 그 뷰의 첫 판이 앉았다.
    --   rematerialize      = 재물질화가 새 판을 얹었다(직전 판이 있는 신설).
    --   validate           = 파이프라인 clean 전이(게이트 통과 + 검역 무플래그).
    --   succession         = 재물질화 뷰의 승계 판정 적용(자동 승계·강등·재승인 요구).
    --   quarantine_release = 사람이 검역을 풀었다(같은 착지 상태의 `validate`와 다른 사건).
    --   approve            = 어드민 일괄 승인.
    --   publish            = 게시 마킹(승격 워커).
    --   hide               = 내림(억제 장부와 같은 순간).
    --   demote             = 반려 강등.
    --   rollback           = 되돌리기 — 지금 나가는 판이 이 판으로 바뀌었다.
    --   unattributed       = 원인 미신고. 위장이 아니라 **드러냄**이다: 신고 없는 전이가 실재한다는
    --                        사실 자체가 배선 공백의 신호다(빈 값이면 그 공백이 안 보인다).
    CONSTRAINT view_status_transition_cause_ck CHECK (cause IN (
        'materialize', 'rematerialize', 'validate', 'succession', 'quarantine_release',
        'approve', 'publish', 'hide', 'demote', 'rollback', 'unattributed'))
);

-- 활동 기록 화면의 접근 경로 — 작품 하나의 최근 전이부터(명령 장부와 병합 소비).
CREATE INDEX IF NOT EXISTS view_status_transition_recent
    ON view_status_transition (anime_id, occurred_at DESC, transition_id DESC);

-- 뷰 하나(또는 판 하나)의 이력 — 「이 뷰가 지나온 길」을 여는 상세 화면.
CREATE INDEX IF NOT EXISTS view_status_transition_target
    ON view_status_transition (anime_id, boundary_n, lang, block_type, version, transition_id);

-- ── 추가 전용 강제(0010 선례) ─────────────────────────────────────────
-- 이력은 사건의 나열이라 지난 행이 바뀌면 그 순간 이력이 아니다. 오기 교정도 UPDATE가 아니라 새
-- 행이어야 한다 — 고쳐 쓸 수 있는 감사 기록은 감사 기록이 아니다.
CREATE OR REPLACE FUNCTION view_status_transition_reject_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '뷰 상태 전이 이력은 추가 전용이다(지난 사건은 고치지도 지우지도 않는다)';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS view_status_transition_append_only ON view_status_transition;
CREATE TRIGGER view_status_transition_append_only
    BEFORE UPDATE OR DELETE ON view_status_transition
    FOR EACH ROW EXECUTE FUNCTION view_status_transition_reject_mutation();

-- ══════════════════════════════════════════════════════════════════════
-- ② 포착 트리거 — materialized_view의 행 신설·상태 변경
-- ══════════════════════════════════════════════════════════════════════
-- 신설(INSERT) 레인의 원인은 **표가 스스로 안다**: 그 4튜플에 앞선 판이 있으면 재물질화고 없으면
-- 첫 산출이다. 세션 변수를 보지 않는 이유가 그것이다 — 아는 사실을 신고에 맡기면 신고가 빠질 때
-- 조용히 `unattributed`가 된다.
--
-- 변경(UPDATE) 레인은 상태가 실제로 달라진 전이만 적는다. 게시 시각 스탬프·검역 확인자처럼 상태를
-- 건드리지 않는 갱신까지 담으면 이력이 "상태 전이 이력"이 아니게 되고, 화면이 볼 것 없는 행으로 찬다.
--
-- 예외 하나 — 되돌리기다. 되돌아간 판은 대개 이미 `published`라 상태 델타가 0인데, **지금 나가는
-- 것이 그 판으로 바뀌었다**는 사건은 실재한다. 델타만 보면 되돌리기가 통째로 이력에서 빠진다.
CREATE OR REPLACE FUNCTION materialized_view_record_transition() RETURNS trigger AS $$
DECLARE
    declared_actor  TEXT := nullif(btrim(coalesce(current_setting('yris.actor', true), '')), '');
    declared_cause  TEXT := nullif(btrim(coalesce(current_setting('yris.cause', true), '')), '');
    declared_reason TEXT := nullif(coalesce(current_setting('yris.reason', true), ''), '');
    has_prior_version BOOLEAN;
BEGIN
    IF TG_OP = 'INSERT' THEN
        SELECT EXISTS (
            SELECT 1 FROM materialized_view v
             WHERE v.anime_id = NEW.anime_id AND v.boundary_n = NEW.boundary_n
               AND v.lang = NEW.lang AND v.block_type = NEW.block_type
               AND v.version < NEW.version
        ) INTO has_prior_version;
        INSERT INTO view_status_transition (
            anime_id, boundary_n, lang, block_type, version,
            from_status, to_status, actor, cause, reason)
        VALUES (
            NEW.anime_id, NEW.boundary_n, NEW.lang, NEW.block_type, NEW.version,
            NULL, NEW.status, coalesce(declared_actor, 'pipeline'),
            CASE WHEN has_prior_version THEN 'rematerialize' ELSE 'materialize' END,
            declared_reason);
        RETURN NULL;
    END IF;

    IF NEW.status IS DISTINCT FROM OLD.status OR declared_cause = 'rollback' THEN
        INSERT INTO view_status_transition (
            anime_id, boundary_n, lang, block_type, version,
            from_status, to_status, actor, cause, reason)
        VALUES (
            NEW.anime_id, NEW.boundary_n, NEW.lang, NEW.block_type, NEW.version,
            OLD.status, NEW.status, coalesce(declared_actor, 'pipeline'),
            coalesce(declared_cause, 'unattributed'), declared_reason);
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS materialized_view_transition_record ON materialized_view;
CREATE TRIGGER materialized_view_transition_record
    AFTER INSERT OR UPDATE ON materialized_view
    FOR EACH ROW EXECUTE FUNCTION materialized_view_record_transition();

-- 기존 행은 백필하지 않는다. 이 표가 서기 전의 전이가 언제 누구에 의해 일어났는지는 **모르는**
-- 것이고, 마이그레이션 시각으로 채우면 전 작품의 모든 뷰가 같은 순간에 같은 사람에게서 전이한
-- 것처럼 보인다(0109 `created_at`·0039와 같은 규율). 이력은 이 시점 이후부터 완결이다.
