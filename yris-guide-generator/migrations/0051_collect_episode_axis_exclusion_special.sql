-- 0051 · collect 소유 · episode_axis_exclusion(0003 확장) — 특별편 사유 + 통산 좌표
--
-- 존재 이유: 재검수 실측 — 원피스 위키의 "Episode 0"(극장판 Strong World 연동, 2010)이 통산
-- 0번으로 축(`episode_axis`)에 앉아 시즌 파생이 그 행을 S1의 1번째로 세면서 **전 회차가 한 칸씩
-- 밀렸다**(통산 1화가 S1·2화로 표기). 연쇄로 시즌요약 뷰 구간이 `startEpNum=0`이 되어 FE 스키마
-- (최소 1) 위반 → 시즌요약 ko/en 격리(`schema_reject`). 제외 축 테이블은 0003에 이미 있는데 이
-- 회차가 라우팅되지 않고 있었다.
--
-- 두 가지가 필요하다:
--   ① `reason` 어휘에 `special` — 무번호(총집편·OVA)·소수(13.5)와 **사유가 다르다**. 앞의 둘은
--      "통산 번호가 없다"이고 이건 "통산 번호가 통산 축 밖(0 이하)"이다. 사유를 뭉치면 어드민·진단이
--      왜 빠졌는지를 잃는다(0038이 매핑 마커에 남긴 것과 같은 규율).
--   ② `episode_ordinal` — 특별편 제외분에만 실리는 통산 좌표. **소급 정리의 좌표**다: 제외 규칙만
--      고치면 신규 수집분만 깨끗해지고 이미 축에 앉은 0번 행은 남는다(재수집은 전부 좌표 키 upsert라
--      사라진 좌표를 덮지 못한다). 무번호·소수 제외분은 통산 번호 자체가 없어 NULL이다.
--
-- ⚠️ 0003은 불변 장부라 CHECK 교체는 이 신규 번호에서 추가형으로 수행한다(선례 0028·0031·0044·0049).

ALTER TABLE episode_axis_exclusion
    DROP CONSTRAINT IF EXISTS episode_axis_exclusion_reason_check;
ALTER TABLE episode_axis_exclusion
    DROP CONSTRAINT IF EXISTS episode_axis_exclusion_reason_ck;
ALTER TABLE episode_axis_exclusion
    ADD CONSTRAINT episode_axis_exclusion_reason_ck CHECK (
        reason IN ('no_number', 'decimal', 'special')
    );

ALTER TABLE episode_axis_exclusion
    ADD COLUMN IF NOT EXISTS episode_ordinal INTEGER;  -- 특별편 제외분의 통산(소급 정리 좌표)

-- ══════════════════════════════════════════════════════════════════════
-- 기적재 오염 행 1회 정리 — 통산 0 이하는 계약상 존재할 수 없다(축 권위 ⓔ = Fandom 통산, 1-기반)
-- ══════════════════════════════════════════════════════════════════════
-- 코드 경로(`purge_episode`)는 그 작품을 **다시 수집할 때** 돈다. 이 문장은 재수집 없이도 이미
-- 게시 표면·시즌 파생을 밀고 있는 행을 지운다. 술어가 구조적(0 이하)이라 정규 회차를 건드릴 수 없다.
-- 파생 → 축 순서로 지운다(중간 실패 시에도 유령 회차가 축에 남지 않는 방향).
DELETE FROM asset_episode_title     WHERE episode_ordinal <= 0;
DELETE FROM anime_meta_episode      WHERE episode_ordinal <= 0;
DELETE FROM source_chunk            WHERE episode_ordinal <= 0;
DELETE FROM episode_source_mapping  WHERE episode_ordinal <= 0;
DELETE FROM episode_axis            WHERE episode_ordinal <= 0;

-- ⚠️ 크로스 슬라이스 1행 — `materialized_view`는 소유다(DDL 0016). **DDL은 건드리지 않고
--    계약 위반 데이터만** 지운다: 경계 0 이하 뷰는 FE 계약(최소 1)을 원리적으로 통과할 수 없다.
--    남겨 두면 축에서 0이 빠진 뒤 영구 고아가 된다 — 재물질화 계획은 축 교집합(`_on_axis`)으로
--    이 행들을 영원히 제외하는데, full_sweep 후보는 `view_markers`에서 직접 나와 그 필터를 타지
--    않는다. 그래서 매 잡 재물질화 → `schema_reject` → **차단형 격리율에 영구 계상**된다(같은 형태의
--    위험을 `assembly._on_axis` docstring이 이미 「적대 검토 confirmed」로 적어 뒀다).
DELETE FROM materialized_view       WHERE boundary_n <= 0;
