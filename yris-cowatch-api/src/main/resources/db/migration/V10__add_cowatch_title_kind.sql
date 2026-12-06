-- 같이보기 작품 종류. TMDB는 TV와 영화에 번호를 따로 매겨 같은 번호가
-- 둘 다 있다. 기존 행은 TV다. 어드민 안에서만 쓰고 조회에는 담지 않는다.
ALTER TABLE cowatch_title
    ADD COLUMN kind VARCHAR(16) NOT NULL DEFAULT 'TV';

-- 유일 키를 (종류, TMDB 번호)로 바꾼다. 이름은 그대로 둔다
-- (admin-api의 409 변환·이름 실재 검사가 이 이름을 상수로 쓴다).
DROP INDEX cowatch_title_tmdb_id_key;
CREATE UNIQUE INDEX cowatch_title_tmdb_id_key
    ON cowatch_title (kind, tmdb_id) WHERE deleted_at IS NULL;
