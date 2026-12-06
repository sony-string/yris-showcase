-- 0171 · extract 소유 · entity 정체성 — 병합 간선(되돌릴 수 있는 합치기)과 이름 분류.
--
-- ① 병합 간선. 종전 정합 병합은 원천 엔티티와 이름 행을 지웠다. 추출 사실(delta_fact)은 추가만 되는
--    표라 그 사실이 가리키던 id가 고아가 되어, 관계도 노드·관계선·능력표 행이 조용히 사라졌다. 이제
--    병합은 `merged_into` 간선으로만 남기고(원천 행·이름 행 보존), 읽는 쪽이 대표 id로 풀어 읽는다
--    (`registry/identity.py`). 되돌리기는 `merged_into = NULL, merge_locked = true`(잠금이 없으면 다음
--    정합이 같은 간선을 다시 만든다). 어드민 SQL 병합은 `merge_origin = 'admin', merge_locked = true`.
-- ② 이름 분류. 관계 대상·능력 사용자 슬롯은 늘 인물 종류로 민팅돼 조직·서술 지칭이 인물처럼 가려지고
--    (「the King」이 24화 전 본문에서 [???]) 인물 글로서리 행이 됐다(조사병단). 정합이 표면 신호로
--    분류해 적는다. 어드민이 `name_class_origin = 'admin'`으로 고치면 정합이 덮지 않는다.

ALTER TABLE entity
    ADD COLUMN IF NOT EXISTS merge_origin TEXT,
    ADD COLUMN IF NOT EXISTS merge_locked BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN IF NOT EXISTS merged_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS name_class TEXT,
    ADD COLUMN IF NOT EXISTS name_class_origin TEXT;

DO $$ BEGIN
    ALTER TABLE entity ADD CONSTRAINT entity_merge_origin_ck CHECK (
        merge_origin IS NULL
        OR merge_origin IN ('reconcile_iso', 'reconcile_cast', 'admin', 'recovered')
    );
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

-- 같은 작품·같은 종류로만, 자기 자신은 안 된다(엉뚱한 종류로 접히면 뷰가 통째로 섞인다).
DO $$ BEGIN
    ALTER TABLE entity ADD CONSTRAINT entity_merged_into_ck CHECK (
        merged_into IS NULL
        OR (
            merged_into <> entity_id
            AND split_part(merged_into, ':', 1) = anime_id::text
            AND split_part(merged_into, ':', 2) = kind
        )
    );
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

DO $$ BEGIN
    ALTER TABLE entity ADD CONSTRAINT entity_name_class_ck CHECK (
        name_class IS NULL OR name_class IN ('person', 'group', 'descriptive', 'kin')
    );
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

DO $$ BEGIN
    ALTER TABLE entity ADD CONSTRAINT entity_name_class_origin_ck CHECK (
        name_class_origin IS NULL OR name_class_origin IN ('reconcile', 'admin')
    );
EXCEPTION WHEN duplicate_object THEN NULL; END $$;

CREATE INDEX IF NOT EXISTS entity_merged_into_idx ON entity (merged_into)
    WHERE merged_into IS NOT NULL;

-- 순환·과도한 사슬 차단 — 읽는 쪽(`identity_from_edges`)도 같은 상한(16)으로 거르지만, 쓰는 순간
-- 막아야 어드민 SQL 실수가 잡 전체를 흔들지 않는다. 가면↔본명 무리(`entity_name.mask_of`로 이어진
-- 두 무리)도 막는다 — 병합은 시점 없는 간선이라, 가면 노드에 본명 인물의 이른 카드·얼굴이 모여 정체가
-- 공개 전에 드러난다. 가면과 본명은 링크로만 잇는다.
CREATE OR REPLACE FUNCTION entity_merged_into_guard() RETURNS trigger AS $$
DECLARE
    cursor_id TEXT := NEW.merged_into;
    root_id TEXT := NEW.merged_into;
    depth INTEGER := 0;
BEGIN
    IF NEW.merged_into IS NULL THEN
        RETURN NEW;
    END IF;
    WHILE cursor_id IS NOT NULL LOOP
        IF cursor_id = NEW.entity_id THEN
            RAISE EXCEPTION 'entity.merged_into cycle: % -> %', NEW.entity_id, NEW.merged_into;
        END IF;
        depth := depth + 1;
        IF depth > 16 THEN
            RAISE EXCEPTION 'entity.merged_into chain too deep from %', NEW.entity_id;
        END IF;
        root_id := cursor_id;
        SELECT merged_into INTO cursor_id FROM entity WHERE entity_id = cursor_id;
    END LOOP;
    IF EXISTS (
        WITH RECURSIVE target_group(id) AS (
            SELECT root_id
            UNION
            SELECT e.entity_id FROM entity e JOIN target_group t ON e.merged_into = t.id
             WHERE e.entity_id <> NEW.entity_id
        ),
        source_group(id) AS (
            SELECT NEW.entity_id
            UNION
            SELECT e.entity_id FROM entity e JOIN source_group s ON e.merged_into = s.id
        )
        SELECT 1 FROM entity_name n
         WHERE (n.entity_id IN (SELECT id FROM source_group)
                AND n.mask_of IN (SELECT id FROM target_group))
            OR (n.entity_id IN (SELECT id FROM target_group)
                AND n.mask_of IN (SELECT id FROM source_group))
    ) THEN
        RAISE EXCEPTION 'entity.merged_into across a mask link: % -> %', NEW.entity_id, NEW.merged_into;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS entity_merged_into_guard_trg ON entity;
CREATE TRIGGER entity_merged_into_guard_trg
    BEFORE INSERT OR UPDATE OF merged_into ON entity
    FOR EACH ROW EXECUTE FUNCTION entity_merged_into_guard();
