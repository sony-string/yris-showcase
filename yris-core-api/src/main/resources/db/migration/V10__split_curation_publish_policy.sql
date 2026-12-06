-- ---------------------------------------------------------------------------
-- 게시 정책을 컬럼에서 테이블로 (decisions.md D-71)
--
-- 이 파일이 따로 존재하는 이유는 사고다. V1 은 v0.0.1 배포(2026-07-28)로 prod 에
-- **이미 적용된** 마이그레이션인데, FDH-99 리뷰가 그 파일 자체를 고쳤고
-- (4db76ef · a98ee10 · 316a53d) v0.0.3 배포가 Flyway 체크섬 검증에서 죽었다.
-- 적용된 마이그레이션은 불변이다 — V1 은 v0.0.2 원본으로 되돌렸고, 그때 V1 에
-- 직접 넣었던 스키마 변경 전부가 이 파일이다. 설계 근거 주석도 여기로 함께 옮겼다.
--
-- ⚠️ V1..V9 를 다시는 고치지 마라. 주석 한 글자도 체크섬(CRC32)을 바꾼다.
--    빈 DB 만 쓰는 테스트는 이 결함을 절대 못 잡는다 — 대조할 이전 체크섬이 없다.
--    pr-ci.yml 의 `migration-immutability` 잡이 기계로 막는다.
--
-- 두 경로의 최종 형태는 같다:
--   빈 DB  : V1(옛 형태) → … → V9 → V10
--   prod   : V4 까지 적용된 상태 → V5 … V9 → V10
-- ---------------------------------------------------------------------------

-- ---------------------------------------------------------------------------
-- ① 게시 정책 테이블
-- ---------------------------------------------------------------------------

-- **행의 존재가 곧 게시**이고 게시 = INSERT · 철회 = DELETE다.
--
-- 컬럼이 아니라 테이블로 뺀 이유는 순서 유일성에 DEFERRABLE 을 걸기 위해서다: 부분 유니크
-- '인덱스'에는 DEFERRABLE 을 붙일 수 없어 두 섹션의 순서 맞바꾸기가 한 트랜잭션 안에서도
-- duplicate key 로 실패했다. 전체 UNIQUE '제약'이 되면서 그 제한이 풀린다. 종전 전체 UNIQUE 를
-- 기각했던 논거("status가 키 구성 컬럼이라 게시 전이가 곧 키 이동이 되어 주 연산인 게시가
-- 기본적으로 실패한다")는 전이가 UPDATE 가 아니라 INSERT/DELETE 가 되면서 소멸했다.
--
-- **부가 컬럼을 넣지 마라.** unpublished_at 같은 소프트 컬럼이 붙는 순간 유일성이
-- '... WHERE unpublished_at IS NULL' 부분 인덱스로 되돌아가 DEFERRABLE 이 다시 불가능해지고,
-- 위 두 근거가 함께 사라진다. 게시 이력이 필요해지면 별도 append-only 테이블로 뺀다.
CREATE TABLE curation_published (
    -- PK 겸 FK다. PK라서 한 섹션이 두 자리를 점할 수 없고(게시는 0..1), RESTRICT 라서 게시
    -- 중인 섹션은 삭제가 막힌다 — "철회부터 하라"가 강제된다. 연쇄 삭제면 섹션을 지우는 순간
    -- 게시 자리가 조용히 비고 남은 섹션들의 순서에 구멍이 난 채 아무 흔적이 없다.
    section_id    BIGINT PRIMARY KEY REFERENCES curation_section (id) ON DELETE RESTRICT,
    display_order INTEGER     NOT NULL,
    -- 게시 이력용이 아니다 — 철회하면 행이 사라지므로 이력을 남기지 않는다. updated_at 갱신은
    -- 쓰기 주체(어드민 · FDH-56) 몫이다: 이 스키마에 갱신 트리거를 두지 않는다.
    --
    -- 타입이 TIMESTAMPTZ 인 것과 created_at 에 DEFAULT 가 붙은 것은 둘 다 규약이다(장부 SD-11):
    -- ① 저장되는 모든 시각은 UTC+0 이며 그 수단이 TIMESTAMPTZ 다(무영역 TIMESTAMP 는 벽시계 숫자만
    --    담아 어느 순간인지 복원할 수 없다) ② created_at 의 원천은 DB 다 — 쓰기 경로가 어드민 크로스
    --    DB·시드·psql 로 갈려 있어 앱 계층에 두면 경로마다 새는 자리가 생긴다. 엔티티는
    --    insertable=false 로 받아만 온다. 둘 다 무증상 위반이라 TimestampCatalogMetaTest 가 카탈로그를
    --    대조하고 ArchUnit 룰 ⑤·⑥ 이 매핑·필드 타입을 막는다.
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- DEFERRABLE INITIALLY IMMEDIATE 는 "거동 무변"이 아니다. 검사가 행 단위에서 문(statement)
    -- 단위로 옮겨진다 — 한 문장 재정렬은 SET CONSTRAINTS 없이 통과하고, 같은 일을 두 문장으로
    -- 쪼개면 첫 문장 끝에서 걸린다. 여러 문장에 걸친 재정렬만 SET CONSTRAINTS ... DEFERRED 가
    -- 필요하다(어느 쪽이든 진짜 중복은 차단된다 — CurationSchemaConstraintTest 가 네 입력으로
    -- 고정한다). 대가: ON CONFLICT 를 쓸 수 없다 — PostgreSQL 이 DEFERRABLE 유니크를 중재자로
    -- 거부하므로 자리 교체는 명시적 DELETE + INSERT 다.
    CONSTRAINT curation_published_display_order_key
        UNIQUE (display_order) DEFERRABLE INITIALLY IMMEDIATE
);

-- ---------------------------------------------------------------------------
-- ② 기존 게시분 이관
-- ---------------------------------------------------------------------------

-- 게시분만 옮긴다 — 새 표현에서 draft 는 "행이 없음"이다. display_order 는 옛 부분 유니크
-- 인덱스가 게시분에 한해 이미 유일성을 보장해 왔으므로 새 전체 UNIQUE 와 충돌할 수 없다.
-- (빈 DB 경로에서는 0건이다. 이 문장은 prod 처럼 데이터가 있는 DB 를 위해 있다.)
INSERT INTO curation_published (section_id, display_order)
SELECT id, display_order
  FROM curation_section
 WHERE publish_status = 'published';

-- ---------------------------------------------------------------------------
-- ③ 옛 표현 철거
-- ---------------------------------------------------------------------------

-- 컬럼을 지우면 그 컬럼에 딸린 인덱스·CHECK 는 자동으로 함께 사라진다. 그래도 명시하는 것은
-- 무엇이 사라지는지가 파일에 남아야 하기 때문이다 — 조용한 소멸은 리뷰가 볼 수 없다.
DROP INDEX curation_section_published_display_order_key;

ALTER TABLE curation_section
    DROP CONSTRAINT curation_section_publish_status_domain,
    DROP COLUMN publish_status,
    DROP COLUMN display_order;

-- 작품 축의 허용값 검증은 DB CHECK 가 아니라 앱(AnimePublishStatus)이 진다 — 값이 하나 늘
-- 때마다 마이그레이션이 따라붙는 것을 피한다(백엔드 컨벤션 "enum 표현"). 매핑되지 않는 값은
-- 조회 시점에 터진다.
ALTER TABLE anime
    DROP CONSTRAINT anime_publish_status_domain;
