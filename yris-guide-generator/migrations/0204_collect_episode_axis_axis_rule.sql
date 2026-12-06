-- 0204 — `episode_axis` 확장(0003): 회차 축을 세운 규칙. 소유: (collect).
--
-- 회차 축은 위키 회차 문서로 선다. 두 경우에 수집이 등록 AniList 항목을 기준으로 축을 세운다 — 한 위키에
-- 여러 부가 살아 위키 번호가 앞 부부터 세는 작품(등록 순서로 1부터 다시 센다), 방영 중이라 위키 문서가
-- 아직 없는 회차(방영 일정으로 문서 없는 행을 세운다). 두 번째 잡부터는 저장된 축이 있어 처음 온보딩
-- 판정이 서지 않으므로, 어느 규칙으로 섰는지를 행에 남겨 다음 잡이 같은 규칙을 탄다.
--
--   'enumerated' = 등록 항목 순서로 번호·시즌을 다시 매긴 축
--   'airing'     = 위키 축 + 방영됐지만 문서 없는 회차
--   NULL         = 위키 축(기존 행 전부 — 채우지 않는다)
--
-- 이 열을 모르는 이전 이미지가 축을 써도 기존 행의 표지는 남는다(축 갱신 열 목록에 없다). 대신 표지 작품에 종전
-- 위키 축을 덮어쓴다 — 한 위키에 여러 부가 사는 작품이면 위키 통산 번호·위키 시즌이다. 그 뒤 새 이미지는 저장된
-- 회차의 시즌 좌표가 바뀌는 축이라 수집을 멈춘다. 표지가 붙은 작품은 이전 이미지 태그로 발주하지 않는다.

ALTER TABLE episode_axis
    ADD COLUMN IF NOT EXISTS axis_rule TEXT;

ALTER TABLE episode_axis
    DROP CONSTRAINT IF EXISTS episode_axis_axis_rule_check;
ALTER TABLE episode_axis
    ADD CONSTRAINT episode_axis_axis_rule_check
    CHECK (axis_rule IS NULL OR axis_rule IN ('enumerated', 'airing'));
