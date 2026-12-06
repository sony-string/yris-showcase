-- 큐레이션 서빙 스키마 (SPEC-FDH-26-curation §7 태스크 0d · ARCH-FDH-26 §4).
--
-- 벤더 분기 폴더를 두지 않는다(2026-07-23 H2 폐기) — 전 계층이 PostgreSQL 단일 엔진이라
-- `classpath:db/migration` 하나가 유일한 위치다.
--
-- 이 스키마가 지는 불변식은 셋이다:
--   ① 저작 텍스트는 공통 `translation` 테이블 한 곳에 살고, 부모는 스칼라 포인터로만 가리킨다.
--   ② 포인터는 1:1 — 상한은 컬럼별 UNIQUE가, 하한(고아 0)은 회수 트리거 + 감사 뷰가 진다.
--   ③ 게시분의 세로 순서는 결정적이다 — 부분 유니크 인덱스가 게시분에만 걸린다(draft는 무제약).
-- 게시 i18n 완전성(published ⟹ ko·en 둘 다 존재)은 **DB가 강제하지 않는다** — 앱(어드민 게시
-- 게이트)이 지고, 누수는 서빙 쪽 ERROR 로그 + 카운터가 관측한다(ARCH §4.6).

-- ---------------------------------------------------------------------------
-- 공통 번역 테이블
-- ---------------------------------------------------------------------------

CREATE TABLE translation (
    id      BIGSERIAL PRIMARY KEY,
    ko_text TEXT,
    en_text TEXT,
    -- 언어 컬럼은 전부 NULL 허용이다 — draft 단계에서 ko만 먼저 쓰고 en을 나중에 채우는
    -- 저작 흐름을 열어 두기 위해서다. DB가 지는 i18n 제약은 아래 not-blank 둘뿐이다:
    -- 공백만 든 값은 "저작됨"과 "미저작" 사이의 제3 상태를 만들어 화면에 빈 줄을 남긴다.
    --
    -- `trim()`이 아니라 문자 클래스로 판정한다 — PostgreSQL의 `trim()`은 기본 제거 문자가
    -- **스페이스 하나뿐**이라 탭·개행만 든 값이 그대로 통과한다.
    CONSTRAINT translation_ko_text_not_blank
        CHECK (ko_text IS NULL OR ko_text ~ '[^[:space:]]'),
    CONSTRAINT translation_en_text_not_blank
        CHECK (en_text IS NULL OR en_text ~ '[^[:space:]]')
);

COMMENT ON TABLE translation IS '저작·소싱 텍스트의 언어별 값. 언어가 행이 아니라 컬럼이라 해소는 조인이 아니라 컬럼 선택이다.';

-- ---------------------------------------------------------------------------
-- 작품 축
-- ---------------------------------------------------------------------------

CREATE TABLE anime (
    id                   BIGSERIAL PRIMARY KEY,
    -- 제목은 인라인 ko/en 병기 컬럼이 아니라 번역 포인터다(2026-07-24 스키마 리뷰).
    title_translation_id BIGINT NOT NULL UNIQUE REFERENCES translation (id),
    genre_code           TEXT,
    total_episodes       INTEGER,
    -- S3 키를 그대로 저장한다. CDN base 접두는 서빙 시점에 서버가 붙인다(D-42).
    cover_asset_key      TEXT   NOT NULL,
    -- 작품 축의 게시 상태 도메인은 섹션 축과 다르다(opened|closed vs draft|published).
    publish_status       TEXT   NOT NULL,
    CONSTRAINT anime_publish_status_domain CHECK (publish_status IN ('opened', 'closed'))
);

-- ---------------------------------------------------------------------------
-- 큐레이션 섹션·항목
-- ---------------------------------------------------------------------------

CREATE TABLE curation_section (
    id                              BIGSERIAL PRIMARY KEY,
    -- 조회 키·경로 세그먼트·캐시 키의 유일 원천(D-47). 언어 불변이라 URL에 안전하다.
    slug                            TEXT    NOT NULL UNIQUE,
    display_order                   INTEGER NOT NULL,
    publish_status                  TEXT    NOT NULL,
    title_translation_id            BIGINT  NOT NULL UNIQUE REFERENCES translation (id),
    -- 부제는 미저작이 정상이라 포인터가 nullable이다. UNIQUE는 NULL을 제약하지 않으므로
    -- "비어 있어도 되지만 공유될 수는 없다"가 그대로 성립한다.
    section_subtitle_translation_id BIGINT UNIQUE REFERENCES translation (id),
    CONSTRAINT curation_section_publish_status_domain
        CHECK (publish_status IN ('draft', 'published'))
);

-- 결정적 세로 순서가 요구되는 것은 게시분뿐이다. 전체 UNIQUE로 걸면 status가 키 구성 컬럼이
-- 되어 게시 전이(draft→published)가 곧 키 이동이 되고, 이 테이블의 주 연산인 게시가
-- 기본적으로 실패한다. 부분 인덱스는 게시분끼리만 보므로 그 전이를 막지 않는다.
CREATE UNIQUE INDEX curation_section_published_display_order_key
    ON curation_section (display_order)
    WHERE publish_status = 'published';

CREATE TABLE curation_item (
    id                                  BIGSERIAL PRIMARY KEY,
    -- 제한 삭제다(택일 2026-07-26). 연쇄 삭제면 섹션 하나를 잘못 지우는 순간 편성이 통째로
    -- 사라진다 — 항목부터 지우라고 요구하는 것이 곧 확인 절차다. 삭제 원자성은 앱 트랜잭션이 진다.
    section_id                          BIGINT  NOT NULL REFERENCES curation_section (id) ON DELETE RESTRICT,
    anime_id                            BIGINT  NOT NULL REFERENCES anime (id) ON DELETE RESTRICT,
    display_order                       INTEGER NOT NULL,
    recommendation_reason_translation_id BIGINT UNIQUE REFERENCES translation (id),
    -- 같은 작품이 한 섹션에 두 번 실리면 카드가 중복 렌더된다. 응답 배열 순서가 곧 렌더
    -- 순서라 FE가 걸러 줄 자리가 없다.
    CONSTRAINT curation_item_section_anime_key UNIQUE (section_id, anime_id),
    -- 항목에는 게시 상태 컬럼이 없으므로(노출은 섹션 ∧ 작품에서 파생) 부분 인덱스가 아니라
    -- 전체 UNIQUE다.
    CONSTRAINT curation_item_section_display_order_key UNIQUE (section_id, display_order)
);

-- ---------------------------------------------------------------------------
-- 고아 번역 행 회수(GC) 트리거
-- ---------------------------------------------------------------------------

-- 포인터 방향이 부모 → 번역이라 ON DELETE CASCADE가 번역 행을 회수하지 못한다(방향이 반대다).
-- 회수를 앱에 두지 않고 DB에 두는 이유는 소유와 실행이 어긋나기 때문이다: 큐레이션의 쓰기
-- 주체는 admin-api인데 스키마는 core-api가 갖는다 — core-api의 서비스 계층에 GC를 두면 실제
-- 삭제 경로에서 한 번도 실행되지 않는다.
--
-- 회수 대상 컬럼명을 **트리거 인자**로 받는다. 인자로 실려 있어야 `pg_get_triggerdef`만으로
-- "이 컬럼이 실제 회수 대상인가"를 기계가 대조할 수 있다(카탈로그 메타테스트) — 트리거 이름
-- 규칙에만 기대면 이름을 잘못 지은 순간 대조가 조용히 눈이 먼다.
CREATE FUNCTION reclaim_translation() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    pointer_column text := TG_ARGV[0];
    previous_id    bigint;
    current_id     bigint;
BEGIN
    previous_id := (to_jsonb(OLD) ->> pointer_column)::bigint;
    IF previous_id IS NULL THEN
        RETURN NULL;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        current_id := (to_jsonb(NEW) ->> pointer_column)::bigint;
        -- `<>`로 판정하면 NULL 비교가 NULL이 되어 "포인터 NULL화"(어드민이 부제를 지우는
        -- 정상 연산)만 조용히 빠진다.
        IF current_id IS NOT DISTINCT FROM previous_id THEN
            RETURN NULL;
        END IF;
    END IF;

    DELETE FROM translation WHERE id = previous_id;
    RETURN NULL;
END;
$$;

COMMENT ON FUNCTION reclaim_translation() IS
    '부모가 놓아 준 번역 행을 회수한다. 인자[0] = 그 부모 테이블의 포인터 컬럼명.';

CREATE TRIGGER anime_title_translation_gc_delete
    AFTER DELETE ON anime
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('title_translation_id');

CREATE TRIGGER anime_title_translation_gc_update
    AFTER UPDATE OF title_translation_id ON anime
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('title_translation_id');

CREATE TRIGGER curation_section_title_translation_gc_delete
    AFTER DELETE ON curation_section
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('title_translation_id');

CREATE TRIGGER curation_section_title_translation_gc_update
    AFTER UPDATE OF title_translation_id ON curation_section
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('title_translation_id');

CREATE TRIGGER curation_section_subtitle_translation_gc_delete
    AFTER DELETE ON curation_section
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('section_subtitle_translation_id');

CREATE TRIGGER curation_section_subtitle_translation_gc_update
    AFTER UPDATE OF section_subtitle_translation_id ON curation_section
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('section_subtitle_translation_id');

CREATE TRIGGER curation_item_reason_translation_gc_delete
    AFTER DELETE ON curation_item
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('recommendation_reason_translation_id');

CREATE TRIGGER curation_item_reason_translation_gc_update
    AFTER UPDATE OF recommendation_reason_translation_id ON curation_item
    FOR EACH ROW EXECUTE FUNCTION reclaim_translation('recommendation_reason_translation_id');

-- ---------------------------------------------------------------------------
-- 감사 뷰(트립와이어)
-- ---------------------------------------------------------------------------

-- 회수 누수의 트립와이어. 이 불변식의 주 목적은 자원 회수가 아니라 **탐지 능력 보존**이다 —
-- 방치된 옛 고아가 n개 있으면 새로 생긴 누수(n→n+1)가 묻힌다.
CREATE VIEW translation_orphan AS
SELECT t.id
  FROM translation t
 WHERE NOT EXISTS (SELECT 1 FROM anime a
                    WHERE a.title_translation_id = t.id)
   AND NOT EXISTS (SELECT 1 FROM curation_section s
                    WHERE s.title_translation_id = t.id)
   AND NOT EXISTS (SELECT 1 FROM curation_section s
                    WHERE s.section_subtitle_translation_id = t.id)
   AND NOT EXISTS (SELECT 1 FROM curation_item i
                    WHERE i.recommendation_reason_translation_id = t.id);

COMMENT ON VIEW translation_orphan IS '어떤 포인터도 가리키지 않는 번역 행. 정상 상태의 기대값은 0이다.';

-- 컬럼별 UNIQUE는 **같은 컬럼**의 중복만 막는다 — 서로 다른 포인터 컬럼이 한 행을 가리키는
-- 공유는 제약으로 표현할 수 없어 이 뷰가 진다. 공유가 성립하면 한쪽 부모를 지울 때 회수
-- 트리거가 다른 부모가 쓰는 텍스트를 지우려 든다.
CREATE VIEW translation_shared AS
SELECT translation_id, count(*) AS reference_count
  FROM (SELECT title_translation_id AS translation_id
          FROM anime
         WHERE title_translation_id IS NOT NULL
        UNION ALL
        SELECT title_translation_id
          FROM curation_section
         WHERE title_translation_id IS NOT NULL
        UNION ALL
        SELECT section_subtitle_translation_id
          FROM curation_section
         WHERE section_subtitle_translation_id IS NOT NULL
        UNION ALL
        SELECT recommendation_reason_translation_id
          FROM curation_item
         WHERE recommendation_reason_translation_id IS NOT NULL) pointers
 GROUP BY translation_id
HAVING count(*) > 1;

COMMENT ON VIEW translation_shared IS '둘 이상의 포인터가 가리키는 번역 행. 1:1 하한 위반의 트립와이어이며 정상 상태의 기대값은 0이다.';
