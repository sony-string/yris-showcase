package com.yris.admin.blocklayout;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 노출 설정이 서 있는 상태를 만든다 — 작품 축과 회차 축은 {@code yris_core}, 블록 생성 사실은 {@code yris_guide_gen}이다.
 *
 * <p>회차 축을 원문 SQL로 넣는 것은 <strong>어드민이 그 표의 쓰기 주체가 아니기 때문</strong>이다. 회차를 만드는 것은 가이드 생성 잡이고, 이
 * 슬라이스에는 그 경로가 없다 — 없는 쓰기 경로를 테스트를 위해 열지 않는다.
 */
public final class BlockLayoutFixtures {

  private BlockLayoutFixtures() {}

  /** 작품 한 행 + 그 제목 번역 행. 어드민은 제목을 저장하지 않으므로 번역 행은 비어 있다. */
  public static long insertAnime(JdbcClient core) {
    Long translationId = insertTranslation(core, null);
    return core.sql(
            """
            INSERT INTO anime (title_translation_id, publish_status)
            VALUES (:translationId, 'closed') RETURNING id
            """)
        .param("translationId", translationId)
        .query(Long.class)
        .single();
  }

  /** 시즌 한 행. */
  public static long insertSeason(JdbcClient core, long animeId, int seasonNumber) {
    return core.sql(
            """
            INSERT INTO season (anime_id, season_number) VALUES (:animeId, :seasonNumber)
            RETURNING id
            """)
        .param("animeId", animeId)
        .param("seasonNumber", seasonNumber)
        .query(Long.class)
        .single();
  }

  /**
   * 회차 한 행.
   *
   * @param titleKo 회차 제목. {@code null}이면 번역 포인터 자체를 두지 않는다 — 소스가 제목을 주지 않은 작품의 모습이다
   */
  public static long insertEpisode(
      JdbcClient core,
      long animeId,
      long seasonId,
      int episodeNumber,
      int absoluteNumber,
      String titleKo) {
    Long translationId = titleKo == null ? null : insertTranslation(core, titleKo);
    return core.sql(
            """
            INSERT INTO episode
                   (season_id, anime_id, episode_number, absolute_number, title_translation_id)
            VALUES (:seasonId, :animeId, :episodeNumber, :absoluteNumber, :translationId)
            RETURNING id
            """)
        .param("seasonId", seasonId)
        .param("animeId", animeId)
        .param("episodeNumber", episodeNumber)
        .param("absoluteNumber", absoluteNumber)
        .param("translationId", translationId)
        .query(Long.class)
        .single();
  }

  /**
   * 회차 여럿을 한 문장으로 — 제목 없이.
   *
   * <p>천 단위 회차를 한 행씩 넣으면 목록 테스트의 준비가 검사보다 오래 걸린다. 제목을 두지 않는 것은 이 준비의 목적이 <strong>규모</strong>이기 때문이다
   * — 제목이 실려 오는지는 한 행짜리 픽스처가 본다.
   *
   * @param firstAbsolute 첫 회차의 통산 번호. 시즌마다 이어지도록 호출부가 옮긴다
   */
  public static void insertEpisodes(
      JdbcClient core, long animeId, long seasonId, int firstAbsolute, int count) {
    core.sql(
            """
            INSERT INTO episode (season_id, anime_id, episode_number, absolute_number)
            SELECT :seasonId, :animeId, number, :firstAbsolute + number - 1
              FROM generate_series(1, :count) AS number
            """)
        .param("seasonId", seasonId)
        .param("animeId", animeId)
        .param("firstAbsolute", firstAbsolute)
        .param("count", count)
        .update();
  }

  private static Long insertTranslation(JdbcClient core, String koText) {
    return core.sql("INSERT INTO translation (ko_text) VALUES (:koText) RETURNING id")
        .param("koText", koText)
        .query(Long.class)
        .single();
  }
}
