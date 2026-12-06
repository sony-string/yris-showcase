-- ---------------------------------------------------------------------------
-- guide_view_tally · trending_snapshot · anime_like · anime_like_daily_snapshot
--   — 지금 많이 보는 가이드 · 작품 좋아요 (FDH-401)
--
-- guide_view_tally: (작품, 보는 사람, 1시간 칸) 한 줄이 「그 사람이 그 시간에 그 작품 가이드를 열었다」 한 번이다.
--   보는 사람은 'u:<회원 번호>' | 'v:<방문자 번호>'. 가이드 조회가 정상(블록이 있음)일 때 core-api 가 넣는다.
-- trending_snapshot: 5분마다 계산한 1~10위. taken_at 은 5분 단위로 내린 시각이라 여러 서버가 같은 칸을 두 번 써도 한 벌이다.
--   is_filler = 24시간 조회로 10개를 못 채워 7일 조회로 채운 줄(순위 변화 표시를 붙이지 않는다).
-- anime_like: 회원 줄과 비회원 줄 중 하나. 취소하면 줄을 지운다. 비회원 줄을 계정으로 옮기지 않는다.
--   created_at 은 어뷰징 되돌리기(시각 구간 삭제)의 기준이다.
-- anime_like_daily_snapshot: 한국 날짜별 작품 좋아요 수 — 되돌린 결과를 비교하는 기준.
--
-- 보관(정리 작업이 지운다): guide_view_tally·trending_snapshot 8일 · anime_like_daily_snapshot 14일 · anime_like 지우지 않음.
--
-- 쓰는 쪽도 읽는 쪽도 core-api 뿐이라 admin_api 권한 블록이 없다.
--
-- 되돌림 SQL: db/rollback/V32__rollback.sql
-- ---------------------------------------------------------------------------

CREATE TABLE guide_view_tally
(
    anime_id    BIGINT                   NOT NULL REFERENCES anime (id) ON DELETE CASCADE,
    viewer_key  TEXT                     NOT NULL,
    hour_bucket TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (anime_id, viewer_key, hour_bucket)
);

CREATE INDEX guide_view_tally_hour_bucket ON guide_view_tally (hour_bucket);

COMMENT ON TABLE guide_view_tally IS '가이드 조회 집계 — (작품, 보는 사람, 1시간 칸) 한 줄이 조회 한 번';
COMMENT ON COLUMN guide_view_tally.viewer_key IS '''u:<회원 번호>'' | ''v:<방문자 번호>''';
COMMENT ON COLUMN guide_view_tally.hour_bucket IS 'date_trunc(''hour'', 조회 시각)';

CREATE TABLE trending_snapshot
(
    taken_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    rank       SMALLINT                 NOT NULL CHECK (rank BETWEEN 1 AND 10),
    anime_id   BIGINT                   NOT NULL REFERENCES anime (id) ON DELETE CASCADE,
    view_count INTEGER                  NOT NULL,
    is_filler  BOOLEAN                  NOT NULL,
    PRIMARY KEY (taken_at, rank)
);

COMMENT ON TABLE trending_snapshot IS '지금 많이 보는 가이드 순위 스냅숏 — 계산할 때마다 1~10위';
COMMENT ON COLUMN trending_snapshot.taken_at IS '계산 시각을 5분 단위로 내린 값';
COMMENT ON COLUMN trending_snapshot.is_filler IS '24시간으로 못 채워 7일 조회로 채운 줄';

CREATE TABLE anime_like
(
    id         BIGSERIAL PRIMARY KEY,
    anime_id   BIGINT                   NOT NULL REFERENCES anime (id) ON DELETE CASCADE,
    user_id    BIGINT REFERENCES users (id) ON DELETE CASCADE,
    visitor_id UUID,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT now(),
    CONSTRAINT ck_anime_like_liker CHECK ((user_id IS NULL) <> (visitor_id IS NULL))
);

CREATE UNIQUE INDEX anime_like_member ON anime_like (anime_id, user_id) WHERE user_id IS NOT NULL;
CREATE UNIQUE INDEX anime_like_visitor ON anime_like (anime_id, visitor_id) WHERE visitor_id IS NOT NULL;
CREATE INDEX anime_like_created_at ON anime_like (created_at);

COMMENT ON TABLE anime_like IS '작품 좋아요 — 회원 줄과 비회원 줄 중 하나. 취소하면 줄을 지운다';

CREATE TABLE anime_like_daily_snapshot
(
    snapshot_date DATE    NOT NULL,
    anime_id      BIGINT  NOT NULL REFERENCES anime (id) ON DELETE CASCADE,
    like_count    INTEGER NOT NULL,
    PRIMARY KEY (snapshot_date, anime_id)
);

COMMENT ON TABLE anime_like_daily_snapshot IS '작품 좋아요 수 하루 스냅숏 — 되돌린 결과를 비교하는 기준(14일 보관)';
COMMENT ON COLUMN anime_like_daily_snapshot.snapshot_date IS '한국 날짜';
