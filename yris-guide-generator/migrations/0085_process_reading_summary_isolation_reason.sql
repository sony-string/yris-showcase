-- 0085 · process 소유 · reading_summary_isolation.reason
-- 요약 폐기 갈래를 행에 남긴다. 지금까지는 길이 상한 위반 격리와 누출 폐기 격리가 같은 모양으로
-- 쌓여(누출 이름 목록이 비었다는 사실만으로 갈래를 되짚어야 했다) 검수 화면에서 편집 품질 문제와
-- 스포일러 문제가 섞였다 — 빈 목록은 「누출 아님」과 「이름 미확보」를 구분하지 못한다.
-- 어휘는 코드의 폐기 갈래 그대로다(pipeline/process/summary.py): leak · over-length · card-shape.
-- card-shape(압축 카드 개수·형태·그룹 귀속 위반)는 물질화가 raw 폴백으로 받는 갈래라 지금은 이 표에
-- 도달하지 않는다 — 어휘를 코드와 갈라 두면 나중에 쓰는 쪽이 제약에 막힌다.
-- enum류는 TEXT+CHECK + 코드 레이어 검증 병행(공통 타입 규약).
--
-- 기존 행은 NULL이다(backfill 없음): 요약 서브스테이지가 매 실행 작품 격리 집합을 권위적으로
-- 교체하므로(0015 주석) 그 작품의 다음 실행에서 사유가 채워진 행으로 갈린다. 사유를 지어내
-- 채우면 그 값이 실행 시점의 판정이 아니라 마이그레이션의 추측이 된다.

ALTER TABLE reading_summary_isolation
    ADD COLUMN IF NOT EXISTS reason TEXT
        CHECK (reason IS NULL OR reason IN ('leak', 'over-length', 'card-shape'));
