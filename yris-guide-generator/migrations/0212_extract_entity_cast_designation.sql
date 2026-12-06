-- 0212 · extract 소유 · entity.cast_designation — 사람이 정한 출연 목록 짝(FDH-355)
--
-- 출연 대조가 짝을 못 정한 인물(후보 0 또는 둘 이상)의 짝을 검수자가 정한 값이다. 값은 AniList 캐릭터 번호
-- (`character_cast.provenance_revision`) 또는 'none'(「해당 없음」 — 무매칭으로 고정, 초상 없이 노드 유지)이다.
-- 행 키(`character_cast.entity_ref`)가 아니라 번호를 담는 이유: 행 키는 이름에서 만든 슬러그라 수집이 이름
-- 표기를 바꾸면 바뀌고, 번호는 그대로다.
--
-- 출연 게이트는 대표 엔티티(병합을 끝까지 따라간 엔티티)의 이 값만 읽는다. 쓰기는 검수 명령
-- `cast_designate`·`cast_designate_clear`의 소화기뿐이다 — 엔티티 upsert(추출의 재등록)는 이 열을 SET 목록에
-- 두지 않아 지우지 않는다.

ALTER TABLE entity ADD COLUMN IF NOT EXISTS cast_designation TEXT;

DO $$ BEGIN
    ALTER TABLE entity ADD CONSTRAINT entity_cast_designation_ck CHECK (
        cast_designation IS NULL
        OR (kind = 'character' AND (cast_designation = 'none' OR cast_designation ~ '^[0-9]+$'))
    );
EXCEPTION WHEN duplicate_object THEN NULL; END $$;
