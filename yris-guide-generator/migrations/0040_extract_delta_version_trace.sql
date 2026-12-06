-- 0040 · extract 소유 · delta_version 생성 런 trace 스탬프(0010 추가형)
--
-- ⚠️ 크로스 슬라이스 경위: 이 컬럼은 extract 소유 테이블의 확장이지만, 요구는 산출물↔관측 연결
--이라는 통합 축에서 나왔고 뷰 쪽 스탬프(0039)와 같은 의미론·같은 세션에서 얹혔다. 소유는
-- 그대로 extract다 — 이후 이 컬럼의 의미 변경·삭제는 extract 슬라이스가 결정한다.
--
-- 값 = 그 버전을 append한 런의 trace_id. delta는 append-only(과거 불변 — 0010 트리거가 UPDATE/DELETE를
-- 거부한다)라 "마지막 쓰기 런"과 "생성 런"이 같다. 재추출은 새 버전 행이므로 버전마다 자기 런을
-- 가리키고, 체인을 훑으면 어느 런이 무엇을 바꿨는지가 행 자체로 남는다.
--
-- 기존 행은 NULL(모름 — 임의 값 채움 금지). 0010은 불변 장부 — 확장은 여기서 추가형으로 수행한다.

ALTER TABLE delta_version
    ADD COLUMN IF NOT EXISTS generated_trace_id TEXT;
