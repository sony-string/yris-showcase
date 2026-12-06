-- 0106 · orchestration 소유(취소 요청 열) + publish 소유(요청 함수·계약 뷰 노출) · 잡 취소 요청
--
-- 존재 이유: 도는 잡을 멈추는 통로가 **프로세스 신호(SIGTERM) 하나뿐**이다. 러너는 이미 단위 경계마다
-- 협조적 취소를 확인해 신규 제출을 멈추고 제출분을 드레인한 뒤 canceled로 종단하지만, 그 신호를
-- 넣으려면 잡이 도는 프로세스에 손이 닿아야 한다 — 어드민 서버는 DB만 보므로, 잘못 발주된 잡을
-- 화면에서 멈출 방법이 0이다(발주는 계약으로 하고 회수는 컨테이너 접근으로 하는 비대칭).
--
-- 그래서 취소를 **잡 행에 적는다**: 어드민은 계약 함수로 요청을 남기고 러너가 단위 경계에서 그 열을
-- 읽어 스스로 멈춘다. 강제 종료가 아니라 요청인 이유는 도는 단위의 산출물과 단계 기록이 어긋나면
-- 안 되기 때문이다 — 신호 경로가 이미 지키는 규율(신규 제출 중단·제출분 드레인·종료 문자 canceled)을
-- 그대로 쓰고, 발동원만 하나 는다.
--
-- ⚠️ **요청은 상태가 아니다.** `pipeline_job.status`는 러너만 옮긴다(전이 가드의 단일 주체). 계약
--    함수가 status를 canceled로 직접 쓰면 아직 도는 러너가 자기 잡 행을 잃고 fencing으로 떨어져
--    종료 문자가 canceled가 아니라 failed가 되고, 그 순간의 단위 기록도 조건부 쓰기에서 통째로
--    거부된다. 요청 열과 상태 열을 가르는 이유가 그것이다.
-- ⚠️ **종단 잡(succeeded·failed·canceled)은 거부한다.** 끝난 잡에 요청을 남기면 아무도 읽지 않는
--    스탬프가 남고, 화면에는 「취소 요청함」이 뜬 채 영영 반영되지 않는다 — 늦었다는 사실은 그 자리에서
--    말해 줘야 다음 행동(새 잡을 안 돌린다·결과를 되돌린다)이 안내된다.
-- ⚠️ 요청 사유는 러너가 읽지 않는다(감사 전용). 자유 서식 문자열이 제어 흐름에 닿는 자리를 만들지
--    않는다 — 러너의 판단은 「요청이 있다/없다」 하나다.
--
-- 0001은 불변 장부라 고치지 않고 추가형 컬럼·제약으로 얹는다(재적용 멱등 — 0028·0089·0097 선례).

ALTER TABLE pipeline_job
    ADD COLUMN IF NOT EXISTS cancel_requested_at TIMESTAMPTZ;  -- NULL = 취소 요청 없음

ALTER TABLE pipeline_job
    ADD COLUMN IF NOT EXISTS cancel_requested_by TEXT;         -- 요청자(감사 — 어드민 이름)

ALTER TABLE pipeline_job
    ADD COLUMN IF NOT EXISTS cancel_reason TEXT;               -- 자유 서식 사유(러너 미소비 — 감사)

-- 요청 시각과 요청자는 함께만 의미가 있다(둘 중 하나만 있는 행은 감사에서 읽을 수 없다 — 0089 규율).
ALTER TABLE pipeline_job DROP CONSTRAINT IF EXISTS pipeline_job_cancel_requested_ck;
ALTER TABLE pipeline_job ADD CONSTRAINT pipeline_job_cancel_requested_ck
    CHECK ((cancel_requested_at IS NULL) = (cancel_requested_by IS NULL));

-- 빈 문자열은 「적었다」와 「안 적었다」를 구분하지 못하게 만든다(행위자 열 공통 규율 — 0096·0097).
ALTER TABLE pipeline_job DROP CONSTRAINT IF EXISTS pipeline_job_cancel_requested_by_ck;
ALTER TABLE pipeline_job ADD CONSTRAINT pipeline_job_cancel_requested_by_ck
    CHECK (cancel_requested_by IS NULL OR btrim(cancel_requested_by) <> '');

-- ══════════════════════════════════════════════════════════════════════
-- contract.request_job_cancel — 취소 요청 적재(비종단 한정·멱등)
-- ══════════════════════════════════════════════════════════════════════
-- 거부 갈래를 사유별로 갈라 던진다: 대상 부재 / 이미 끝난 잡. 하나로 뭉치면 운영자는 「잡 번호를
-- 잘못 적었나, 늦었나」를 화면에서 구분할 수 없다.
-- 재요청은 최초 스탬프를 유지하고 성공을 돌려준다(멱등 — 반환의 의미가 「이 잡은 취소 요청 상태다」라서
-- 두 번째 호출을 실패로 돌리면 재수행이 곧 오류가 된다).
-- ⚠️ 계약 관례상 행위자는 필수인데 PG는 기본값 있는 파라미터 뒤에 기본값 없는 파라미터를 두지 못한다
--    → 선례대로 DEFAULT NULL + 본문 NOT NULL 강제.
-- ⚠️ SECURITY DEFINER: admin-api는 raw `pipeline_job` GRANT가 없다(부패 방지 계층).
CREATE OR REPLACE FUNCTION contract.request_job_cancel(
    job_id UUID,
    actor_name TEXT DEFAULT NULL,
    reason TEXT DEFAULT NULL
) RETURNS BOOLEAN
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, contract, pg_temp
AS $$
DECLARE
    now_ts       TIMESTAMPTZ := now();
    current_st   TEXT;
    already_at   TIMESTAMPTZ;
BEGIN
    IF actor_name IS NULL OR btrim(actor_name) = '' THEN
        RAISE EXCEPTION '행위자 이름은 필수다(취소 요청자 감사)';
    END IF;

    -- 행 잠금 뒤 판정한다 — 조회와 갱신 사이에 러너의 종단 전이가 끼면 끝난 잡에 요청이 붙는다.
    SELECT pj.status, pj.cancel_requested_at INTO current_st, already_at
      FROM pipeline_job pj
     WHERE pj.job_id = request_job_cancel.job_id
       FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION '취소 요청 대상 잡이 없다: %', request_job_cancel.job_id;
    END IF;
    IF current_st IN ('succeeded', 'failed', 'canceled') THEN
        RAISE EXCEPTION '종단 잡은 취소 대상이 아니다(이미 %로 끝났다): %',
            current_st, request_job_cancel.job_id;
    END IF;
    IF already_at IS NOT NULL THEN
        RETURN true;  -- 이미 요청 상태 — 최초 스탬프 유지(멱등).
    END IF;

    UPDATE pipeline_job pj
       SET cancel_requested_at = now_ts,
           cancel_requested_by = btrim(request_job_cancel.actor_name),
           cancel_reason       = request_job_cancel.reason
     WHERE pj.job_id = request_job_cancel.job_id
       AND pj.cancel_requested_at IS NULL
       AND pj.status NOT IN ('succeeded', 'failed', 'canceled');
    RETURN true;
END;
$$;

-- ══════════════════════════════════════════════════════════════════════
-- contract.v_job_status 개정 — 취소 요청 노출(0104 전문 교체)
-- ══════════════════════════════════════════════════════════════════════
-- 요청을 적기만 하고 표면에 안 실으면 어드민 화면은 「내가 누른 취소가 접수됐는지」를 알 수 없고,
-- 아직 running인 잡을 보며 요청이 유실됐다고 판단해 같은 요청을 반복한다. 컬럼은 **끝에 붙인다** —
-- `CREATE OR REPLACE VIEW`가 기존 컬럼의 이름·타입·순서를 그대로 요구한다. 본체는 **0104 정의 그대로**다
-- (0104도 이 뷰를 전문 교체했으므로, 0097 기준으로 다시 쓰면 단계별 단위 수 키가 사라진다).
CREATE OR REPLACE VIEW contract.v_job_status AS
WITH stages(node, ord) AS (
    VALUES ('collect', 1), ('mapping_validate', 2), ('subtitle_derive', 3), ('extract', 4),
           ('reconcile', 5), ('score', 6), ('enrich', 7), ('process', 8), ('materialize', 9)
),
-- 단계별 status·isolated_count·단위 수 집계(InMemoryJobStore.stage_states 로직 동형):
--   __stage__ 판정 행 우선 → 없으면 단위 행 집계(running>failed>완료-판정전=running>pending).
stage_agg AS (
    SELECT
        j.job_id,
        s.node,
        s.ord,
        COALESCE(
            sv.status,
            CASE
                WHEN bool_or(u.status = 'running') THEN 'running'
                WHEN bool_or(u.status = 'failed') THEN 'failed'
                WHEN count(u.job_id) > 0 AND bool_and(u.status = 'done') THEN 'running'
                WHEN count(u.job_id) > 0 THEN 'pending'
                ELSE 'pending'
            END
        ) AS status,
        COALESCE(sv.isolated_count, count(*) FILTER (WHERE u.isolated))::int AS isolated_count,
        count(u.job_id)::int AS unit_count,                                  -- 단위 실행 기록 수
        count(*) FILTER (WHERE u.status = 'done')::int AS succeeded_count    -- 그중 성공분
    FROM pipeline_job j
    CROSS JOIN stages s
    LEFT JOIN pipeline_step_state sv
        ON sv.job_id = j.job_id AND sv.node = s.node AND sv.unit_key = '__stage__'
    LEFT JOIN pipeline_step_state u
        ON u.job_id = j.job_id AND u.node = s.node AND u.unit_key <> '__stage__'
    GROUP BY j.job_id, s.node, s.ord, sv.status, sv.isolated_count
)
SELECT
    pj.job_id,
    pj.anime_id,
    COALESCE(pj.job_type, 'invalid') AS job_type,
    COALESCE(
        (SELECT sa.node FROM stage_agg sa
         WHERE sa.job_id = pj.job_id AND sa.status <> 'done'
         ORDER BY sa.ord LIMIT 1),
        'done'
    ) AS current_stage,
    (SELECT jsonb_object_agg(
                sa.node,
                jsonb_build_object(
                    'status', sa.status,
                    'isolated_count', sa.isolated_count,
                    'unit_count', sa.unit_count,
                    'succeeded_count', sa.succeeded_count))
     FROM stage_agg sa WHERE sa.job_id = pj.job_id) AS stage_states,
    pj.status,
    pj.failure_reason,
    pj.started_at,
    pj.finished_at,
    pj.requested_by,                     -- 발주자(NULL = 미지정 발주 — 이관 전 명령줄 실행)
    pj.cancel_requested_at,              -- 취소 요청 접수 시각(NULL = 요청 없음)
    pj.cancel_requested_by               -- 취소 요청자(감사 — 어드민 이름)
FROM pipeline_job pj;

-- ══════════════════════════════════════════════════════════════════════
-- GRANT — 신규 표면분(계약 스키마만, raw 미부여)
-- ══════════════════════════════════════════════════════════════════════
DO $$ BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'yris_admin_api') THEN
        GRANT EXECUTE ON FUNCTION
            contract.request_job_cancel(UUID, TEXT, TEXT) TO yris_admin_api;
    END IF;
END $$;
