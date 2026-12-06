-- 온라인 애니 티어표(ARCH-FDH-392 §4 데이터 모델). 표 6개를 한 번에 만든다.
-- 실시간 배치의 정본은 Redis(cowatch:tier:board:{boardId}:state)이고, 이 표들은 5초마다 모아 반영한 사본이다(LD-3).

-- 작품 풀 — 모든 티어표가 같이 쓰는 작품 목록. 어드민(yris-admin-api)이 직접 쓴다(LD-9).
-- anime_id는 yris_core anime.id의 논리 참조다(외래키·전파 없음).
CREATE TABLE tier_item (
    id               bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    title            varchar(100) NOT NULL,
    poster_asset_key text,
    anime_id         bigint,
    status           varchar(10)  NOT NULL DEFAULT 'ACTIVE'
                     CHECK (status IN ('ACTIVE', 'ARCHIVED', 'DELETED')),
    sort_order       integer      NOT NULL,
    created_at       timestamptz  NOT NULL DEFAULT now(),
    updated_at       timestamptz  NOT NULL DEFAULT now()
);

-- 티어표 — 방문자 번호당 하나(owner_visitor_id UNIQUE). seq는 RDS에 반영된 마지막 이동 번호다.
CREATE TABLE tier_board (
    id               bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    board_uid        varchar(34)  NOT NULL UNIQUE,
    owner_visitor_id uuid         NOT NULL UNIQUE,
    title            varchar(40)  NOT NULL,
    seq              bigint       NOT NULL DEFAULT 0,
    like_count       integer      NOT NULL DEFAULT 0,
    comment_count    integer      NOT NULL DEFAULT 0,
    viewer_count     integer      NOT NULL DEFAULT 0,  -- 보는 사람 수 사본, 추천순 정렬 전용(LD-15)
    last_active_at   timestamptz  NOT NULL DEFAULT now(),
    created_at       timestamptz  NOT NULL DEFAULT now()
);
CREATE INDEX ix_tier_board_recommended ON tier_board (viewer_count, like_count, id);
CREATE INDEX ix_tier_board_created ON tier_board (created_at, id);

-- 어드민 간편 변경 제목 「멋진 티어표n」의 n. 같은 제목 수를 세지 않고 이 번호를 하나씩 받는다(어드민만 쓴다).
CREATE SEQUENCE tier_board_title_seq;

-- 배치 — S~D에 놓인 작품만 행이 있다. 행이 없으면 미선정이다(LD-5).
-- sort_key는 fractional index라 문자 코드 순(COLLATE "C")으로 비교해야 클라이언트와 순서가 같다.
CREATE TABLE tier_placement (
    board_id bigint      NOT NULL REFERENCES tier_board (id) ON DELETE CASCADE,
    item_id  bigint      NOT NULL REFERENCES tier_item (id),
    tier     char(1)     NOT NULL CHECK (tier IN ('S', 'A', 'B', 'C', 'D')),
    sort_key varchar(64) COLLATE "C" NOT NULL,
    seq      bigint      NOT NULL,
    PRIMARY KEY (board_id, item_id)
);

-- 좋아요 — 방문자 번호당 하나.
CREATE TABLE tier_board_like (
    board_id   bigint      NOT NULL REFERENCES tier_board (id) ON DELETE CASCADE,
    visitor_id uuid        NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (board_id, visitor_id)
);

-- 댓글 — parent_id가 있으면 답글이다(답글의 부모는 최상위 댓글 — 서비스가 검사한다).
-- 작성자는 회원(member_id) 또는 비회원(guest_name + password_hash) 둘 중 하나다.
-- author_visitor_id는 응답에 내리지 않는다.
CREATE TABLE tier_comment (
    id                bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    board_id          bigint       NOT NULL REFERENCES tier_board (id) ON DELETE CASCADE,
    parent_id         bigint       REFERENCES tier_comment (id),
    member_id         uuid,
    guest_name        varchar(20),
    password_hash     varchar(100),
    author_visitor_id uuid,
    body              varchar(500) NOT NULL,
    reply_count       integer      NOT NULL DEFAULT 0,
    deleted_at        timestamptz,
    created_at        timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_tier_comment_author CHECK (
        (member_id IS NOT NULL AND guest_name IS NULL AND password_hash IS NULL)
        OR (member_id IS NULL AND guest_name IS NOT NULL AND password_hash IS NOT NULL))
);
CREATE INDEX ix_tier_comment_board_top ON tier_comment (board_id, id) WHERE parent_id IS NULL;
CREATE INDEX ix_tier_comment_parent    ON tier_comment (parent_id, id) WHERE parent_id IS NOT NULL;

-- 신고 — 신고자는 'member:{uuid}' 또는 'visitor:{uuid}'. 같은 신고자가 같은 댓글을 두 번 신고하지 못한다.
CREATE TABLE tier_comment_report (
    id           bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    comment_id   bigint       NOT NULL REFERENCES tier_comment (id) ON DELETE CASCADE,
    reporter_key varchar(50)  NOT NULL,
    reason       varchar(20)  NOT NULL
                 CHECK (reason IN ('ABUSE', 'SPOILER', 'ADVERTISING', 'FLOOD', 'OTHER')),
    reason_text  varchar(200),
    status       varchar(10)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'RESOLVED')),
    resolution   varchar(20)  CHECK (resolution IN ('DISMISSED', 'COMMENT_DELETED')),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    resolved_at  timestamptz,
    CONSTRAINT uq_tier_comment_report UNIQUE (comment_id, reporter_key)
);
CREATE INDEX ix_tier_comment_report_status   ON tier_comment_report (status, comment_id);
CREATE INDEX ix_tier_comment_report_reporter ON tier_comment_report (reporter_key, created_at);

-- 어드민 읽기·쓰기 권한(작품 풀·티어표 제목·댓글·신고 관리). 역할이 없는 로컬·테스트에서는 건너뛴다(V3과 같은 방식).
-- 배치·좋아요 표와 DELETE는 주지 않는다 — 작품 삭제는 상태 DELETED, 댓글 삭제는 deleted_at이다.
-- 기본 권한(DEFAULT PRIVILEGES)은 주지 않는다.
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'admin_api') THEN
        GRANT SELECT, INSERT, UPDATE ON tier_item TO admin_api;
        GRANT SELECT, UPDATE ON tier_board, tier_comment, tier_comment_report TO admin_api;
        GRANT USAGE ON SEQUENCE tier_board_title_seq TO admin_api;
    ELSE
        RAISE NOTICE 'role admin_api 가 없어 티어표 표 GRANT 를 건너뛴다';
    END IF;
END $$;
