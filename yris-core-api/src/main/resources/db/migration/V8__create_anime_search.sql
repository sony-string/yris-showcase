-- 검색 정규화 함수 + 별칭 테이블 (SPEC-FDH-27-list §3).
-- 규칙(순서가 규칙이다): NFKC → lower → 공백·구두점 제거.
-- lower()·POSIX 문자 클래스는 LC_CTYPE 종속 — 운영·테스트의 인코딩(UTF-8)·로케일(비-C) 동일성이
-- 착수 게이트다(통합 테스트 PostgresEnvironmentGateIT가 단언한다). IMMUTABLE 선언은 유지한다 —
-- 규모가 커져 pg_trgm GIN 표현식 인덱스로 되돌릴 때 그 인덱스가 요구한다.
CREATE FUNCTION anime_search_norm(input text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    SET search_path = pg_catalog
AS $$
  SELECT regexp_replace(
           lower(normalize(input, NFKC)),
           '[[:space:][:punct:]]', '', 'g')
$$;

-- 검색 전용 1:N 키워드 축. 표시되지 않으며 검색 매칭에만 참여한다. 쓰기 = 어드민(이 슬라이스는 읽기만).
-- 정규화 유니크 인덱스는 두지 않는다(2026-07-30 리뷰 확정 — SD-9 개정): 중복 별칭은 작품별 최소 등급
-- 집약이 흡수하므로 검색 결과에 무영향이고, 중복 방지는 어드민 쓰기 경로 몫이다.
--
-- FK가 RESTRICT인 것은 curation 스키마의 규약과 같다 — 별칭이 남은 작품을 지우려면 별칭부터
-- 지우라고 요구하는 것이 확인 절차다. created_at 규약은 장부 SD-11(TIMESTAMPTZ · DB DEFAULT).
CREATE TABLE anime_alias (
    id          BIGSERIAL PRIMARY KEY,
    anime_id    BIGINT NOT NULL REFERENCES anime (id) ON DELETE RESTRICT,
    alias       VARCHAR(200) NOT NULL
        CONSTRAINT anime_alias_norm_not_empty CHECK (anime_search_norm(alias) <> ''),
    alias_kind  VARCHAR(20) NOT NULL,
    lang_code   VARCHAR(2),
    source_kind VARCHAR(20) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

COMMENT ON TABLE anime_alias IS '검색 전용 별칭 축. 표시 경로에 나가지 않는다 — 매칭에만 참여한다(ARCH-FDH-27 LD-9).';
COMMENT ON FUNCTION anime_search_norm(text) IS '검색 정규화 — NFKC → lower → 공백·구두점 제거. 매칭 규칙의 단일 소유자(ARCH-FDH-27 LD-11).';
