-- 0200 · materialize 소유 · 다시 만들어질 뷰 기록 `view_rebuild_pending`
--
-- 「사실만 반영」 잡은 원천 사실을 고치고 채점·임베딩까지만 하고 뷰는 만들지 않는다. 그 잡 끝에서 조립의 LLM
-- 없는 입력 지문 비교를 단독으로 돌려, 다음 증분 잡에서 다시 만들어질 뷰를 뷰별로 여기 남긴다. 잡 메모리의 변경
-- 장부는 잡이 끝나면 버려져 이 기록 없이는 다음 잡이 바뀐 사실을 모른다 — 새 회차 발주 잡은 앞 회차 뷰를
-- 보지 않으므로 그 뷰가 영영 다시 만들어지지 않는다. 그래서 이 표는 표시용이 아니라 **재생성 대상 원천**이다:
-- 모든 증분·온보딩 잡이 조립 후보에 원어 행을 더하고 지문 비교로 거른다.
--
-- 행은 뷰 하나(원어 + 같은 자리 기존 번역 뷰). 사실만 반영 잡이 작품 단위로 통째로 다시 쓴다(실행 중 가드).
-- 지우는 자리: 그 뷰를 다시 계산한 지문으로 쓴 조립(새 판·제자리 갱신·격리 포함), 비교 결과 지문이 같음.
-- 번역 행은 같은 자리 원어 행이 남아 있으면 지우지 않는다. 이 뷰만 고치기·대표 판 지정·되돌리기는 지우지 않는다.
--
--   cause               원어만 — 'corrected' = 사람의 원천 사실 교정이 닿은 뷰(NULL = 그 밖의 바뀜)
--   expected_input_hash 원어만 — 기록 때 계산한 조립 전 입력 지문. 다시 만드는 잡은 그 뷰의 새 지문이 이 값과
--                       같을 때만 승계 원인에 교정을 더한다(그 사이 다른 변화가 끼면 지금처럼 승인이 풀린다)
--   recorded_job_id     기록한 사실만 반영 잡(외래 키 없음 — 잡 행은 정리 대상이 아니다)

CREATE TABLE IF NOT EXISTS view_rebuild_pending (
    anime_id            BIGINT      NOT NULL,
    boundary_n          INTEGER     NOT NULL,
    lang                TEXT        NOT NULL CHECK (lang IN ('en', 'ko')),
    block_type          TEXT        NOT NULL,
    cause               TEXT        CHECK (cause IS NULL OR cause = 'corrected'),
    expected_input_hash TEXT,
    recorded_job_id     UUID        NOT NULL,
    recorded_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (anime_id, boundary_n, lang, block_type),
    CONSTRAINT view_rebuild_pending_source_only_ck
        CHECK (lang = 'en' OR (cause IS NULL AND expected_input_hash IS NULL))
);

COMMENT ON TABLE view_rebuild_pending IS
    '다음 증분 잡에서 다시 만들어질 뷰(사실만 반영 잡이 작품 단위로 다시 씀) — 재생성 대상 원천';
