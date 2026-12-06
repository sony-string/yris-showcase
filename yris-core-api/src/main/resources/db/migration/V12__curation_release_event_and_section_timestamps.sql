-- ---------------------------------------------------------------------------
-- 게시 이력 테이블 신설 + 섹션 타임스탬프 (FDH-147)
--
-- 쓰기 주체는 어드민 서버(yris-admin-api)이고 스키마 소유는 이 레포다 — 게시 정책
-- 표(curation_published)와 같은 소속 구조다. 게시 구성 반영과 이력 기록이 **한
-- 트랜잭션**이어야 "기록 누락 0건"이 성립하므로 이력 표는 yris_core 에 산다(어드민
-- DB 에 두면 두 DB 를 한 트랜잭션에 묶을 수 없어 그 보장이 사라진다).
-- ---------------------------------------------------------------------------

-- ---------------------------------------------------------------------------
-- ① 게시 이력 (append-only)
-- ---------------------------------------------------------------------------

-- 반영 한 번 = 행 하나다. 수정·삭제하지 않는다 — 이력은 소급해 채울 수 없는 데이터다.
--
-- 구성 스냅샷이 섹션을 참조하지 않고 JSONB 로 제 안에 굳는 이유는 둘이다: 섹션이
-- 삭제된 뒤에도 그때 뭐가 나갔는지 읽혀야 하고, 살아 있어도 그 뒤 개명됐다면 지금
-- 이름이 아니라 그때 이름을 보여줘야 한다. 영문 제목까지 저장하되(저장은 넓게),
-- 응답에는 이력 카드가 실제로 그리는 값만 싣는다(응답은 좁게 — 어드민 서버 몫).
--
-- applied_at 의 원천은 DB 다(curation_published.created_at 과 같은 규약) — 쓰기
-- 경로가 어드민 크로스 DB·시드·psql 로 갈릴 수 있어 앱 계층에 두면 경로마다 새는
-- 자리가 생긴다. 엔티티는 insertable=false 로 받아만 온다.
CREATE TABLE curation_release_event (
    id          BIGSERIAL PRIMARY KEY,
    applied_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    actor_name  TEXT        NOT NULL,
    -- 적용 후 게시 구성 전량. 원소 하나 = 그때 나간 섹션 하나:
    -- [{"section_id", "slug", "title_ko", "title_en", "display_order"}, ...]
    -- 전량 비우기 반영은 빈 배열로 남는다 — "그때 아무것도 나가지 않았다"도 이력이다.
    composition JSONB       NOT NULL
);

COMMENT ON TABLE curation_release_event IS
    '게시 구성 반영 이력(append-only). 반영과 같은 트랜잭션으로 적재된다 — 기록 누락 0건이 수용 기준이다.';
COMMENT ON COLUMN curation_release_event.composition IS
    '적용 후 게시 구성 스냅샷 — 참조가 아니라 값이다. 섹션 삭제·개명 후에도 그때 구성이 읽힌다.';

-- ---------------------------------------------------------------------------
-- ② 섹션 타임스탬프
-- ---------------------------------------------------------------------------

-- 어드민 큐레이션 화면의 목록 정렬이 「게시 중은 게시 순서, 보관은 최근 저장순」이라
-- 보관 섹션에 "마지막으로 저장된 순간"이 있어야 하는데, V1 의 curation_section 에는
-- 시각 컬럼이 없다. curation_published 가 이미 따르는 공통 규약(TIMESTAMPTZ ·
-- created_at DEFAULT 는 DB 원천)을 그대로 가져온다. 기존 행은 ADD COLUMN 의
-- DEFAULT 가 마이그레이션 시각으로 채운다 — 진짜 저작 시각은 알 수 없으므로
-- "모르는 과거"를 지어내는 대신 도입 시각을 기준점으로 삼는다.
--
-- updated_at 갱신은 쓰기 주체(어드민 서버) 몫이다 — curation_published 와 같은
-- 이유로 이 스키마에 갱신 트리거를 두지 않는다.
ALTER TABLE curation_section
    ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT now();

COMMENT ON COLUMN curation_section.updated_at IS
    '마지막 저작 저장 시각. 갱신은 어드민 서버의 저장 경로가 진다 — 보관 섹션 정렬 축(FDH-147).';
