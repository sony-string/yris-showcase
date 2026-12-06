-- 로컬 확인용 큐레이션 시드.
--
-- **`db/migration`에 두지 않는다.** 그쪽은 스키마 권위(Flyway 단독)의 자리이고, 거기 넣으면 이 데모
-- 데이터가 배포 환경까지 따라간다. 이 파일은 손으로 돌리는 개발 편의 스크립트다.
--
-- core-api에는 이 테이블들에 INSERT 하는 프로덕션 코드가 **없다** — 큐레이션의 쓰기 주체는
-- 어드민(크로스 DB 직접)이고 그 수단은 전역 🔴 D-37로 아직 막혀 있다. 그래서 로컬에서 화면을
-- 채우려면 이렇게 원본에 직접 넣는 수밖에 없다.
--
-- 값은 FE의 MSW 픽스처(`yris-core-web/src/mocks/handlers.ts`)와 **일부러 같게** 맞췄다 —
-- 목을 켜고 본 화면과 실서버로 본 화면이 같아야, 둘이 갈릴 때 그 차이가 곧 결함 신호가 된다.
-- 커버는 키만 저장하고 base는 서버가 붙이므로, `YRIS_ASSET_BASE_URL=https://cdn.yris.test`로
-- 띄우면 목과 **문자 단위로 동일한** URL이 내려간다.

BEGIN;

-- 재실행 가능하게 비우고 시작한다.
-- curation_published 는 CASCADE 가 어차피 끌고 오지만 손으로 나열한다 — 무엇을 비우는지가
-- 이 스크립트에 다 보여야 한다.
TRUNCATE curation_published, curation_item, curation_section,
    anime_alias, episode, season, anime
    RESTART IDENTITY CASCADE;

-- 번역 행은 GC 트리거가 회수하지만 TRUNCATE에는 트리거가 걸리지 않으므로 손으로 회수한다
-- (그러지 않으면 고아 번역 행이 남아 감사 뷰가 오염된다).
--
-- 테이블째 비우지 않는 이유: 고객센터 카테고리의 이름·설명도 번역 행을 가리키는데 그쪽은
-- 마이그레이션이 심은 고정 데이터다. 함께 날리면 CASCADE 가 카테고리까지 끌고 가서 로컬에서
-- 고객센터가 통째로 빈 화면이 된다 — 이 스크립트를 한 번 돌린 뒤 문의 폼이 404 로 죽는 사고가
-- 실제로 났다. 그래서 위 TRUNCATE 가 참조를 끊고 남은 것만 지운다.
DELETE FROM translation t
 WHERE NOT EXISTS (SELECT 1
                     FROM inquiry_category c
                    WHERE c.label_translation_id = t.id
                       OR c.description_translation_id = t.id);

DO $$
DECLARE
  v_section  bigint;
  v_anime    bigint;
  v_title    bigint;
  v_subtitle bigint;
  v_reason   bigint;
BEGIN
  ---------------------------------------------------------------- 섹션 1 (부제 있음)
  INSERT INTO translation (ko_text, en_text)
       VALUES ('지금 뜨는 작품', 'Trending now') RETURNING id INTO v_title;
  INSERT INTO translation (ko_text, en_text)
       VALUES ('이번 주 가장 많이 읽힌 가이드', 'Most read guides this week')
    RETURNING id INTO v_subtitle;
  INSERT INTO curation_section (slug, title_translation_id, section_subtitle_translation_id)
       VALUES ('now-trending', v_title, v_subtitle)
    RETURNING id INTO v_section;
  -- 게시 = 이 행의 존재다(decisions.md D-71). 순서도 여기 실린다.
  INSERT INTO curation_published (section_id, display_order) VALUES (v_section, 1);

  -- 선택 필드가 다 찬 카드
  INSERT INTO translation (ko_text, en_text)
       VALUES ('별의 항해자', 'Voyager of Stars') RETURNING id INTO v_title;
  INSERT INTO anime (title_translation_id, genre_code, total_episodes,
                     cover_asset_key, publish_status)
       VALUES (v_title, 'action', 24, 'covers/101.jpg', 'opened') RETURNING id INTO v_anime;
  INSERT INTO translation (ko_text, en_text)
       VALUES ('1화부터 세계관이 열린다', 'The world opens up from episode one')
    RETURNING id INTO v_reason;
  INSERT INTO curation_item (section_id, anime_id, display_order,
                             recommendation_reason_translation_id)
       VALUES (v_section, v_anime, 1, v_reason);

  -- nullable 3개가 전부 빈 카드 — degrade가 예외가 아니라 일상임을 화면에서 바로 본다
  INSERT INTO translation (ko_text, en_text)
       VALUES ('느린 계절', 'Slow Season') RETURNING id INTO v_title;
  INSERT INTO anime (title_translation_id, genre_code, total_episodes,
                     cover_asset_key, publish_status)
       VALUES (v_title, NULL, NULL, 'covers/102.jpg', 'opened') RETURNING id INTO v_anime;
  INSERT INTO curation_item (section_id, anime_id, display_order,
                             recommendation_reason_translation_id)
       VALUES (v_section, v_anime, 2, NULL);

  -- 비공개 작품 — 편성은 돼 있지만 응답에 도달하지 않아야 한다(itemCount도 2로 남는다)
  INSERT INTO translation (ko_text, en_text)
       VALUES ('공개 전 작품', 'Not opened yet') RETURNING id INTO v_title;
  INSERT INTO anime (title_translation_id, genre_code, total_episodes,
                     cover_asset_key, publish_status)
       VALUES (v_title, 'action', 13, 'covers/999.jpg', 'closed') RETURNING id INTO v_anime;
  INSERT INTO curation_item (section_id, anime_id, display_order,
                             recommendation_reason_translation_id)
       VALUES (v_section, v_anime, 3, NULL);

  ---------------------------------------------------------------- 섹션 2 (부제 없음)
  INSERT INTO translation (ko_text, en_text)
       VALUES ('입문자 추천', 'Great first watches') RETURNING id INTO v_title;
  INSERT INTO curation_section (slug, title_translation_id, section_subtitle_translation_id)
       VALUES ('beginner-friendly', v_title, NULL)
    RETURNING id INTO v_section;
  INSERT INTO curation_published (section_id, display_order) VALUES (v_section, 2);

  INSERT INTO translation (ko_text, en_text)
       VALUES ('첫 번째 여름', 'The First Summer') RETURNING id INTO v_title;
  INSERT INTO anime (title_translation_id, genre_code, total_episodes,
                     cover_asset_key, publish_status)
       VALUES (v_title, 'fantasy', 12, 'covers/201.jpg', 'opened') RETURNING id INTO v_anime;
  INSERT INTO translation (ko_text, en_text)
       VALUES ('사전 지식 없이 볼 수 있다', 'No background knowledge needed')
    RETURNING id INTO v_reason;
  INSERT INTO curation_item (section_id, anime_id, display_order,
                             recommendation_reason_translation_id)
       VALUES (v_section, v_anime, 1, v_reason);

  ---------------------------------------------------------------- 섹션 3 (부제 있음)
  INSERT INTO translation (ko_text, en_text)
       VALUES ('장편 정주행', 'Long-running epics') RETURNING id INTO v_title;
  INSERT INTO translation (ko_text, en_text)
       VALUES ('완주까지 함께', 'All the way to the finale') RETURNING id INTO v_subtitle;
  INSERT INTO curation_section (slug, title_translation_id, section_subtitle_translation_id)
       VALUES ('long-running', v_title, v_subtitle)
    RETURNING id INTO v_section;
  INSERT INTO curation_published (section_id, display_order) VALUES (v_section, 3);

  INSERT INTO translation (ko_text, en_text)
       VALUES ('끝없는 항로', 'Endless Route') RETURNING id INTO v_title;
  INSERT INTO anime (title_translation_id, genre_code, total_episodes,
                     cover_asset_key, publish_status)
       VALUES (v_title, 'action', 865, 'covers/301.jpg', 'opened') RETURNING id INTO v_anime;
  INSERT INTO curation_item (section_id, anime_id, display_order,
                             recommendation_reason_translation_id)
       VALUES (v_section, v_anime, 1, NULL);

  ---------------------------------------------------------------- 미게시 섹션
  -- 부트스트랩에 slug 자체가 내려가지 않아야 한다. `/items`로 직접 쳐도 404다.
  -- 미게시를 표현하는 데 아무 값도 필요 없다 — curation_published 행을 만들지 않으면 끝이다.
  INSERT INTO translation (ko_text, en_text)
       VALUES ('편성 중인 섹션', 'Draft section') RETURNING id INTO v_title;
  INSERT INTO curation_section (slug, title_translation_id, section_subtitle_translation_id)
       VALUES ('draft-only', v_title, NULL);
END $$;

---------------------------------------------------------------- 회차 축 + 검색 별칭 (FDH-110·111·117 데모)
-- 회차 축이 없으면 가이드 조회가 URL 검증(회차 실존)에서 404라 화면 데모가 아예 안 된다.
-- 쓰기 주체는 어드민(D-37)이고 여기서는 로컬 화면을 채우는 용도로만 직접 넣는다 — 위 큐레이션과 같은 지위.
-- 작품은 id가 아니라 ko 제목으로 찾는다(RESTART IDENTITY 순서 결합을 문면에 남기지 않기 위해).
-- 시즌 s개 × 시즌당 e화. absolute_number는 (시즌-1)*화수 + 회차 — V7 backfill과 같은 규칙.
-- pg_temp 함수라 세션이 끝나면 사라진다 — 스키마에 아무것도 남기지 않는다.
CREATE FUNCTION pg_temp.seed_axis(p_ko_title text, p_seasons int, p_episodes_per_season int)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
  v_anime bigint;
BEGIN
  SELECT a.id INTO STRICT v_anime
    FROM anime a JOIN translation t ON t.id = a.title_translation_id
   WHERE t.ko_text = p_ko_title;
  WITH s AS (
    INSERT INTO season (anime_id, season_number)
    SELECT v_anime, n FROM generate_series(1, p_seasons) n
    RETURNING id, season_number
  )
  INSERT INTO episode (season_id, anime_id, episode_number, absolute_number)
  SELECT s.id, v_anime, e.n, (s.season_number - 1) * p_episodes_per_season + e.n
    FROM s, generate_series(1, p_episodes_per_season) e(n);
END $$;

SELECT pg_temp.seed_axis('별의 항해자', 2, 12);  -- totalEpisodes 24와 정합 — 게시본 시드(LocalGuideDynamoDbConfiguration)의 대상
SELECT pg_temp.seed_axis('느린 계절', 1, 4);
SELECT pg_temp.seed_axis('첫 번째 여름', 1, 12);
SELECT pg_temp.seed_axis('끝없는 항로', 1, 12);  -- totalEpisodes 865의 일부만 — 로컬 데모 축소분
-- '공개 전 작품'은 축을 만들지 않는다 — closed라 어차피 응답에 도달하지 않는다.

-- 검색 별칭(FDH-110) — 원제(ja)·로마자·약칭이 제목 2축(ko/en) 밖에서 매칭되는 데모.
INSERT INTO anime_alias (anime_id, alias, alias_kind, lang_code, source_kind)
SELECT a.id, x.alias, x.kind, x.lang, 'admin'
  FROM anime a
  JOIN translation t ON t.id = a.title_translation_id
 CROSS JOIN (VALUES ('星の航海者',        'official',     'ja'),
                    ('Hoshi no Koukaisha', 'romaji',       NULL),
                    ('별항',               'abbreviation', NULL)) x(alias, kind, lang)
 WHERE t.ko_text = '별의 항해자';

COMMIT;

-- 정상 상태의 기대값은 둘 다 0이다. 하나라도 0이 아니면 GC 트리거나 1:1 규약이 샜다는 뜻이다.
SELECT (SELECT count(*) FROM translation_orphan) AS orphan_translations,
       (SELECT count(*) FROM translation_shared) AS shared_translations;
