-- 0032 · materialize 소유 · materialized_view 입력 해시 2층 확장(0016 추가형)
-- 전체 입력 해시(`input_hash` — 재물질화 판별 권위) ⊃ 프로즈 영향 해시(`prose_input_hash` —
-- 데이터-only 성분(삽입곡 링크 상태·회차 제목·FE 계약 버전) 제외분). 둘을 **병행 영속**한다.
-- 프로즈 영향 해시는 뷰층 하네스 재채점 멱등 키(quality_review.target_content_id)이자
-- semantic 자문 기록 식별 키의 축이라, 데이터-only 변경 재물질화가 LLM 단계를 재발화
-- 하지 않는 보장이 이 컬럼 위에 선다. 0016은 불변 장부 — 확장은 여기서 추가형으로 수행한다.
--
-- 기존 행은 빈 문자열로 채운다: 빈 값은 '어느 프로즈 버전으로 채점됐는지 모름'이고, 재물질화 시
-- 새 해시와 달라 **재채점 쪽으로** 떨어진다(스킵 오판 0 — 실패 방향이 과채점).

ALTER TABLE materialized_view
    ADD COLUMN IF NOT EXISTS prose_input_hash TEXT NOT NULL DEFAULT '';
