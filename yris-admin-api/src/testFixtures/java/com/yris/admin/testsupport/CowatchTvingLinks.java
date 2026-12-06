package com.yris.admin.testsupport;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 시험 데이터에 TVING 링크 행을 넣는다 — 편성·봇 통합 시험이 「고른 OTT 링크」 판정을 볼 재료(SPEC-FDH-409-admin §3.6).
 *
 * <p>그 같이보기 작품에 TVING 작품 행이 없으면 하나({@code P001336142}, 자막판) 만들고 그 행을 출처로 링크를 넣는다.
 */
public final class CowatchTvingLinks {

  public static final String TITLE_ID = "P001336142";

  private CowatchTvingLinks() {}

  /**
   * @param runtimeSec 링크 행 길이 — null이면 비운다
   */
  public static void insert(
      JdbcClient cowatchDb,
      long cowatchTitleId,
      long episodeId,
      String videoId,
      Integer runtimeSec) {
    Long ref =
        cowatchDb
            .sql(
                "SELECT id FROM cowatch_ott_title WHERE cowatch_title_id = :titleId"
                    + " AND provider = 'TVING' AND deleted_at IS NULL")
            .param("titleId", cowatchTitleId)
            .query(Long.class)
            .optional()
            .orElseGet(
                () ->
                    cowatchDb
                        .sql(
                            """
                            INSERT INTO cowatch_ott_title
                                (cowatch_title_id, provider, external_id, found_by, attach_order,
                                 version, bundle_code)
                            VALUES (:titleId, 'TVING', :external, 'SEARCH', 1, 'SUB', 'T100003269')
                            RETURNING id
                            """)
                        .param("titleId", cowatchTitleId)
                        .param("external", TITLE_ID)
                        .query(Long.class)
                        .single());
    cowatchDb
        .sql(
            """
            INSERT INTO cowatch_episode_link
                (cowatch_episode_id, provider, video_id, ott_title_ref, link_source, runtime_sec)
            VALUES (:episodeId, 'TVING', :videoId, :ref, 'AUTO', :runtime)
            """)
        .param("episodeId", episodeId)
        .param("videoId", videoId)
        .param("ref", ref)
        .param("runtime", runtimeSec)
        .update();
  }

  /** 그 회차의 TVING 링크 행을 지운다(링크 떼기와 같은 모양). */
  public static void delete(JdbcClient cowatchDb, long episodeId) {
    cowatchDb
        .sql(
            "DELETE FROM cowatch_episode_link WHERE cowatch_episode_id = :episodeId"
                + " AND provider = 'TVING'")
        .param("episodeId", episodeId)
        .update();
  }
}
