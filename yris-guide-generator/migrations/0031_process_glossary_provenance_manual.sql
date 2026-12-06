-- 0031 · process 소유 · glossary_entry provenance 확장(0012 추가형)
-- 수기 교정 보호: 표기 교정 소화가 행을 provenance='manual'로 전이하고, 재생성은 manual 행을
-- 덮지 않는다(anime_meta 수기 보호와 동형). manual은 llm-generated 위험 신호 큐에서 자연 제외.
-- 0012는 불변 장부 — CHECK 교체는 여기서 추가형으로 수행한다.

ALTER TABLE glossary_entry
    DROP CONSTRAINT IF EXISTS glossary_entry_provenance_check;

ALTER TABLE glossary_entry
    ADD CONSTRAINT glossary_entry_provenance_check
    CHECK (provenance IN ('exact-match', 'llm-generated', 'manual'));
