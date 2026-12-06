-- 0038 — `episode_source_mapping` 확장(0003): 소스 리비전 + fail-loud 마커. 소유: (collect).
--
-- 공백 발견 경위: 0003의 `provenance`는 **교정 채널**(auto|manual) 어휘인데, 코드가 싣는
-- `SourceMapping.provenance`는 `adapters.base.Provenance`(소스, 리비전)다 — TMDB 매핑 불가 항목은
-- `Provenance(source='tmdb', revision=<페이지 리비전>)`을 싣는다(`collect/node.py`). 두 값이 한
-- 컬럼에 겹쳐 있어, PG로 옮기는 순간 **리비전이 소실**되거나 CHECK에 걸린다.
--
-- 같은 자리에서 `marker`(fail-loud 사유 — "조용한 드롭 금지")도 담을 컬럼이 없었다. 마커가
-- 없으면 매핑 불가 큐는 "왜 실패했는지"를 잃은 목록이 된다(수동 교정의 유일한 단서다).

ALTER TABLE episode_source_mapping
    ADD COLUMN IF NOT EXISTS provenance_revision TEXT;  -- 소스 리비전(교정 채널과 별개 축)

ALTER TABLE episode_source_mapping
    ADD COLUMN IF NOT EXISTS marker TEXT;               -- fail-loud 사유(NULL = 정상 매핑)

CREATE INDEX IF NOT EXISTS episode_source_mapping_unmapped
    ON episode_source_mapping (anime_id)
    WHERE episode_ordinal IS NULL;                      -- 수동 교정 큐(케이스 28)
