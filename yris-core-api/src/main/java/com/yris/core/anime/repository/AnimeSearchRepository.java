package com.yris.core.anime.repository;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 게시 작품 목록·검색 조회. 쓰기 메서드를 두지 않는다 — 작품·별칭의 쓰기 주체는 어드민(크로스 DB 직접)이다.
 *
 * <p><strong>Spring Data 인터페이스가 아니라 {@link JdbcClient}인 이유</strong>: {@code Anime} 엔티티는 curation
 * 도메인 소유이고, 도메인 크로스 참조는 service 계층만 허용된다(ArchUnit 룰 5). 이 조회는 엔티티 매핑이 필요 없는 순수 네이티브 투영이라 엔티티를 복제하는
 * 대신 JDBC로 내려간다 — DB 함수({@code anime_search_norm}) 호출·CTE·집약이 다 네이티브 문면이다.
 */
@Repository
public class AnimeSearchRepository {

  /**
   * 「사용자 웹 목록에 나오는 작품」의 판정 — 목록 질의와 단건 판정이 이 한 줄을 함께 쓴다.
   *
   * <p>둘을 따로 적으면 목록의 게시 판정이 바뀔 때 단건 판정만 옛 기준으로 남아, 목록에 없는 작품에 요청이 쌓이거나 목록에 있는 작품이 404 가 된다.
   */
  private static final String PUBLISHED_ANIME = "a.publish_status = 'opened'";

  /** 요청 언어의 표시 제목 — 투영과 정렬이 같은 식을 쓴다. */
  private static final String DISPLAY_TITLE =
      "CASE WHEN :lang = 'ko' THEN t.ko_text ELSE t.en_text END";

  /**
   * 정규화·매칭·등급 산출은 전부 DB 함수 {@code anime_search_norm} 한 곳에 산다 — 애플리케이션이 규칙을 재구현하지 않는다(ARCH LD-11).
   * 정규화 결과가 빈 문자열이면(미지정·공백·구두점만) 등급 산출을 건너뛰고 전량을 돌려주는 판정까지 SQL 안에서 한다. 그 판정 결과를 {@code searched}
   * 칸으로 함께 내보낸다 — 목록과 검색은 묶음 규칙이 달라 서비스가 이 값으로 가르는데, 정규화를 서비스가 다시 하지 않기 위해서다.
   *
   * <p>매칭은 공식 제목 2축(ko·en) ∪ 별칭의 합집합을 작품별 최소(최선) 등급으로 집약한 뒤 카드 필드를 조인해 투영한다 — 한 작품이 여러 축으로 걸려도 행은
   * 하나다. <strong>jp 축이 없는 것은 스키마 실측이다</strong> — {@code translation}에 {@code jp_text} 컬럼이 없다(V1
   * curation 스키마 · SPEC-FDH-27-list의 3축 전제와 어긋나는 지점, 원제 검색은 {@code anime_alias}(lang {@code ja})가
   * 흡수한다). 등급: 0 완전 일치 · 1 전방 일치 · 2 그 외 부분 일치. NULL 축은 STRICT 함수가 NULL로 만들어 매칭에서 자동으로 빠진다.
   *
   * <p>정렬: 등급 오름차순(목록 경로는 전부 같은 등급) → 표시 제목 가나다순 → PK 오름차순. 표시 제목은 {@code ko-x-icu}로 비교한다 — 운영 DB의
   * 기본 정렬 규칙(en_US.UTF-8 libc)은 한글을 가나다순으로 놓지 않는다. 이 규칙에서는 한글이 라틴 문자보다 앞에 온다. PostgreSQL은 {@code
   * ORDER BY} 식 안에서 출력 별칭을 참조하지 못해 표시 제목 식을 한 번 더 쓴다. <strong>이 순서는 화면의 최종 순서가 아니다</strong> —
   * 강조·가이드 준비 중 묶음은 가이드 열람 판정이 끝난 뒤 서비스가 안정 정렬로 나누고, 묶음 안에서는 이 순서가 그대로 남는다.
   *
   * <p>매칭이 {@code LIKE}가 아니라 {@code position()}인 이유: 검색어의 {@code %}·{@code _}가 와일드카드로 해석될 자리를 아예
   * 없앤다 (정규화가 구두점을 제거하지만, 해석 규칙 자체를 남기지 않는 것이 한 겹 더 싸다).
   *
   * <p>작품 게시 판정은 화이트리스트({@code publish_status = 'opened'})다 — 새 상태가 늘 때 조용히 뚫리지 않게(curation과 같은
   * 규약).
   */
  private static final String FIND_PUBLISHED_CARDS =
      """
      WITH input AS (
        SELECT coalesce(anime_search_norm(:q), '') AS nq
      ),
      axis AS (
        SELECT a.id AS anime_id, anime_search_norm(t.ko_text) AS tgt
          FROM anime a JOIN translation t ON t.id = a.title_translation_id
        UNION ALL
        SELECT a.id, anime_search_norm(t.en_text)
          FROM anime a JOIN translation t ON t.id = a.title_translation_id
        UNION ALL
        SELECT al.anime_id, anime_search_norm(al.alias) FROM anime_alias al
      ),
      graded AS (
        SELECT x.anime_id,
               min(CASE
                     WHEN x.tgt = i.nq THEN 0
                     WHEN position(i.nq IN x.tgt) = 1 THEN 1
                     ELSE 2
                   END) AS grade
          FROM axis x
         CROSS JOIN input i
         WHERE i.nq <> '' AND x.tgt IS NOT NULL AND position(i.nq IN x.tgt) > 0
         GROUP BY x.anime_id
      )
      SELECT a.id AS anime_id,
             %1$s AS title,
             a.cover_asset_key,
             a.genre_code,
             a.total_episodes,
             a.list_badge,
             i.nq <> '' AS searched
        FROM anime a
        LEFT JOIN translation t ON t.id = a.title_translation_id
       CROSS JOIN input i
        LEFT JOIN graded g ON g.anime_id = a.id
       WHERE %2$s
         AND (i.nq = '' OR g.anime_id IS NOT NULL)
       ORDER BY CASE WHEN i.nq = '' THEN 0 ELSE g.grade END,
                (%1$s) COLLATE "ko-x-icu",
                a.id
      """
          .formatted(DISPLAY_TITLE, PUBLISHED_ANIME);

  private static final String IS_PUBLISHED =
      "SELECT EXISTS (SELECT 1 FROM anime a WHERE a.id = :animeId AND %s)"
          .formatted(PUBLISHED_ANIME);

  private final JdbcClient jdbcClient;

  public AnimeSearchRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /** 그 작품이 공개 목록에 나오는가 — 없는 작품도 {@code false} 다. */
  public boolean isPublished(long animeId) {
    return Boolean.TRUE.equals(
        jdbcClient.sql(IS_PUBLISHED).param("animeId", animeId).query(Boolean.class).single());
  }

  /**
   * 게시 작품 카드 목록 — {@code q}의 정규화 결과가 비면 전량, 아니면 매칭분만(등급 → 표시 제목 → id 순).
   *
   * @param lang 표시 언어({@code en|ko}) — 웹 경계에서 이미 검증된 값이다.
   * @param q 검색어. {@code null} 허용(목록 경로).
   */
  public List<AnimeCardRow> findPublishedCards(String lang, String q) {
    return jdbcClient
        .sql(FIND_PUBLISHED_CARDS)
        .param("lang", lang)
        .param("q", q)
        .query(
            (rs, rowNum) ->
                new AnimeCardRow(
                    rs.getLong("anime_id"),
                    rs.getString("title"),
                    rs.getString("cover_asset_key"),
                    rs.getString("genre_code"),
                    rs.getObject("total_episodes", Integer.class),
                    rs.getString("list_badge"),
                    rs.getBoolean("searched")))
        .list();
  }
}
