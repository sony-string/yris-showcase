package com.yris.admin.subtitlemapping;

import com.yris.admin.job.GuideGenJobFixtures;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 자막 매핑 탭이 읽는 회차 축의 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>매핑·부재 행은 {@code OverviewFixtures}를, 등록 설정은 {@code GuideGenJobFixtures}를 재사용하고, 여기는 형제 픽스처에 없는
 * 것 하나만 든다 — <strong>처리된</strong> 회차 축 행. 시즌 축 표면({@code v_anime_season_axis})의 모수가 {@code
 * collection_status = 'success'}뿐이라, 기본값({@code pending})으로 심은 축 행은 표면에 실리지 않는다.
 */
public final class SubtitleMappingFixtures {

  private SubtitleMappingFixtures() {}

  /**
   * 처리에 성공한 회차 축 행 — 시즌 축 표면에 실리는 유일한 갈래다.
   *
   * <p>{@code map_subtitle_file}의 「축에 있는 회차」 판정도 이 테이블을 본다(처리 상태 무관) — 한 행이 두 판정의 재료다.
   */
  public static void insertProcessedEpisode(
      JdbcClient client, long animeId, int season, int inSeasonNo, int episodeOrdinal) {
    client
        .sql(
            """
            INSERT INTO episode_axis
                   (anime_id, episode_ordinal, season, in_season_no,
                    source_revision, collection_status)
            VALUES (:animeId, :episodeOrdinal, :season, :inSeasonNo, 'fixture', 'success')
            """)
        .param("animeId", animeId)
        .param("episodeOrdinal", episodeOrdinal)
        .param("season", season)
        .param("inSeasonNo", inSeasonNo)
        .update();
  }

  /** 픽스처 전량 삭제 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM subtitle_absence_issue").update();
    client.sql("DELETE FROM episode_source_mapping").update();
    client.sql("DELETE FROM episode_axis").update();
    GuideGenJobFixtures.clear(client);
  }
}
