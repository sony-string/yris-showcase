-- 0198 · orchestration 소유 · pipeline_job 잡 유형에 fact_apply
--
-- 「사실만 반영」 잡은 원천 사실 명령만 소화하고 채점·임베딩·다시 만들어질 뷰 기록까지만 한다(뷰를 쓰지
-- 않는다). 회차 구간이 없어 진행 회차·다음 증분 시작점을 움직이지 않으므로 진행 요약 뷰(0125)와 잡 상태
-- 뷰(0192)는 그대로다 — 두 뷰 모두 job_type을 문자열로 그대로 싣는다.
--
-- 0001의 CHECK는 이름 없이 인라인으로 선언돼 PG가 이름을 지었다. 이름을 짐작해 DROP ... IF EXISTS로
-- 지우면, 짐작이 틀렸을 때 아무것도 안 지운 채 새 CHECK만 더해 옛 두 값 CHECK가 그대로 남는다 — 그러면
-- fact_apply 잡 행 INSERT가 적용 때가 아니라 실행 때 실패한다. 그래서 정의에 job_type이 든 CHECK를 전부
-- 찾아 지우고, 남은 것이 있으면 적용을 멈춘다.

DO $$
DECLARE
    con record;
BEGIN
    FOR con IN
        SELECT c.conname
        FROM pg_constraint c
        WHERE c.conrelid = 'pipeline_job'::regclass
          AND c.contype = 'c'
          AND pg_get_constraintdef(c.oid) LIKE '%job_type%'
    LOOP
        EXECUTE format('ALTER TABLE pipeline_job DROP CONSTRAINT %I', con.conname);
    END LOOP;
    IF EXISTS (
        SELECT 1
        FROM pg_constraint c
        WHERE c.conrelid = 'pipeline_job'::regclass
          AND c.contype = 'c'
          AND pg_get_constraintdef(c.oid) LIKE '%job_type%'
    ) THEN
        RAISE EXCEPTION 'pipeline_job job_type CHECK가 남아 있다 — 새 CHECK를 세우지 않는다';
    END IF;
END
$$;

ALTER TABLE pipeline_job ADD CONSTRAINT pipeline_job_job_type_ck
    CHECK (job_type IS NULL OR job_type IN ('onboarding', 'incremental', 'fact_apply'));
