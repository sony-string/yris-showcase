-- 0039 · materialize 소유 · materialized_view 생성 런 trace 스탬프(0016 추가형)
-- 뷰 행이 "어느 런의 산출인가"를 답하는 컬럼. 값 = 그 행을 **마지막으로 쓴 런**의 trace_id
-- (`pipeline_job.trace_id`·Langfuse 트레이스 id와 같은 값)라, 어드민 검수 화면의 뷰 행에서 그
-- 산출 런의 관측 트레이스로 바로 건너갈 수 있다.
--
-- 콜 단위 관측 id는 싣지 않는다: 뷰 하나가 여러 콜(번역·하네스·semantic)의 산출이라 한
-- 컬럼으로 대표할 수 없고, 콜은 트레이스 안에서 행의 기존 좌표(작품·경계·언어·블록) + 단계 스팬
-- 그룹핑으로 특정된다. 관측 id를 산출 경로에 관통시키는 배선이 없다는 뜻이기도 하다.
--
-- 기존 행은 NULL로 남는다: 이 컬럼이 생기기 전에 쓰인 행은 어느 런이 만들었는지 **모르는** 것이고,
-- 임의 값으로 채우면 없는 딥링크를 있다고 말하는 행이 된다. 0016은 불변 장부 — 확장은 여기서 추가형.

ALTER TABLE materialized_view
    ADD COLUMN IF NOT EXISTS generated_trace_id TEXT;
