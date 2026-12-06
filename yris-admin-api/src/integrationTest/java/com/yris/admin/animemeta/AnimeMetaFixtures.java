package com.yris.admin.animemeta;

import com.yris.admin.job.GuideGenJobFixtures;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 회차 메타 탭이 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>운영에서 어드민은 이 테이블들에 권한이 없다 — 읽기는 뷰, 쓰기는 계약 함수뿐이다. 그런데 이 탭이 읽는 상태 대부분에는 대응하는 쓰기 계약이 없다(회차 수집·소스
 * 매핑은 파이프라인이 만든다). 그 상태를 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다.
 *
 * <p>작품 제목 축과 정리는 {@link GuideGenJobFixtures}가 이미 소유하므로 여기서 다시 만들지 않는다.
 */
public final class AnimeMetaFixtures {

  /** 수집 기본 유래 — 파이프라인이 자동으로 가져온 값. */
  public static final String COLLECTED = "collected";

  /** 사람이 고친 값의 유래 — 재수집이 덮지 않는다. */
  public static final String MANUAL = "manual";

  /** 회차 제목 소스의 이름. 현재 계약이 싣는 유일한 비자막 소스다. */
  public static final String SOURCE_TMDB = "tmdb";

  private AnimeMetaFixtures() {}

  /**
   * 회차 메타 행 하나 — 수집된 두 언어 제목.
   *
   * <p>유래를 값과 함께 넣는다. 계약이 «값과 유래는 함께 서거나 함께 빈다»를 제약으로 걸어 두어 하나만 넣으면 삽입이 거부된다.
   *
   * @param titleEn 영어 제목. {@code null}이면 미확보다
   * @param titleKo 한국어 제목. {@code null}이면 미확보이며 수기 입력 대상이다
   */
  public static void insertEpisodeMeta(
      JdbcClient client, long animeId, int episodeOrdinal, String titleEn, String titleKo) {
    client
        .sql(
            """
            INSERT INTO anime_meta_episode
                   (anime_id, episode_ordinal, episode_title_en, episode_title_en_provenance,
                    episode_title_ko, episode_title_ko_provenance)
            VALUES (:animeId, :episodeOrdinal, :titleEn, :provenanceEn, :titleKo, :provenanceKo)
            """)
        .param("animeId", animeId)
        .param("episodeOrdinal", episodeOrdinal)
        .param("titleEn", titleEn)
        .param("provenanceEn", titleEn == null ? null : COLLECTED)
        .param("titleKo", titleKo)
        .param("provenanceKo", titleKo == null ? null : COLLECTED)
        .update();
  }

  /**
   * 회차 축의 회차 하나 — 제목 교정 계약이 «축에 실재하는가»를 묻는 자리다.
   *
   * <p>회차 메타 행과 다른 표다. 축에 없는 회차의 교정을 계약이 거부하므로, 교정을 태우는 케이스는 이 행이 함께 있어야 한다.
   */
  public static void insertEpisodeAxis(JdbcClient client, long animeId, int episodeOrdinal) {
    client
        .sql(
            """
            INSERT INTO episode_axis (anime_id, episode_ordinal, source_revision)
            VALUES (:animeId, :episodeOrdinal, 'fixture')
            """)
        .param("animeId", animeId)
        .param("episodeOrdinal", episodeOrdinal)
        .update();
  }

  /** 회차에 붙은 소스 항목 — 목록에는 실리지만 처리 대상은 아니다. */
  public static void insertMappedSource(
      JdbcClient client, long animeId, String sourceKey, int episodeOrdinal) {
    insertSourceMapping(client, animeId, SOURCE_TMDB, sourceKey, episodeOrdinal, null, null, null);
  }

  /** 아직 회차에 못 붙은 소스 항목 — 검수 필요 갈래이며 실패 사유와 소스측 스냅샷을 함께 든다. */
  public static void insertUnmappedSource(
      JdbcClient client, long animeId, String sourceKey, String marker) {
    insertSourceMapping(
        client,
        animeId,
        SOURCE_TMDB,
        sourceKey,
        null,
        marker,
        "Luffy's Past! Enter Red-Haired Shanks!",
        "1999-11-17");
  }

  /**
   * 소스 매핑 행 하나.
   *
   * @param episodeOrdinal 붙은 통산 회차. {@code null}이면 계약 뷰가 그 행을 검수 필요로 산출한다
   * @param marker 실패 갈래 코드. 해소된 행에는 없다
   */
  public static void insertSourceMapping(
      JdbcClient client,
      long animeId,
      String source,
      String sourceKey,
      Integer episodeOrdinal,
      String marker,
      String sourceTitleEn,
      String sourceAirDate) {
    client
        .sql(
            """
            INSERT INTO episode_source_mapping
                   (anime_id, source_id, episode_ordinal, source_key, provenance,
                    provenance_revision, marker, source_title_en, source_air_date)
            VALUES (:animeId, :source, :episodeOrdinal, :sourceKey, 'auto',
                    '37854:2026-08-01', :marker, :sourceTitleEn, :sourceAirDate)
            """)
        .param("animeId", animeId)
        .param("source", source)
        .param("episodeOrdinal", episodeOrdinal)
        .param("sourceKey", sourceKey)
        .param("marker", marker)
        .param("sourceTitleEn", sourceTitleEn)
        .param("sourceAirDate", sourceAirDate)
        .update();
  }

  /** 픽스처 전량 삭제 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM review_command").update();
    client.sql("DELETE FROM episode_source_mapping").update();
    client.sql("DELETE FROM episode_axis").update();
    GuideGenJobFixtures.clear(client);
  }
}
