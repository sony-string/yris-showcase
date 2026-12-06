-- 0155 · materialize 소유 · materialized_view 기계 승계 표식(0016 추가형 — raw 전용·노출 없음)
--
-- A-2 승계 갈래(원천 상태 유래): 번역 뷰는 원어가 승인 계열이고 새 신호가 0이면 기계 재번역도
-- 자동 승계된다(contracts/succession.judge_succession의 번역 뷰 갈래). 그 승계는 사람 해소분
-- 승계와 감사에서 갈려야 한다 — 사람이 그 번역 문장을 직접 본 적이 없다는 뜻이라, 표본 감사·
-- 「기계 승계로 게시된 번역이 몇 건인가」 질의의 축이 값으로 있어야 한다.
--
-- raw 컬럼만 추가한다 — 계약 뷰 노출은 연기(화면 필요가 서면 그때 계약 라운드로 세운다).

ALTER TABLE materialized_view
    ADD COLUMN IF NOT EXISTS succession_from_source BOOLEAN NOT NULL DEFAULT false;

COMMENT ON COLUMN materialized_view.succession_from_source IS
    '이 판의 승계가 원천(원어) 상태 유래(기계 승계)인가 — 사람 해소분 승계와 감사 분리(raw 전용)';
