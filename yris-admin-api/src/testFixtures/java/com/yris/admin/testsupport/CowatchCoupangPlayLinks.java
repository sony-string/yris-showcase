package com.yris.admin.testsupport;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 쿠팡플레이 링크 행 넣기 — 봇·편성 시험이 쿠팡플레이 범위를 만들 때 쓴다(cowatch-extension#66, {@link CowatchTvingLinks}와
 * 같은 꼴). 작품 하나에 쿠팡플레이 OTT 행 하나를 두고, 그 작품 회차마다 AUTO 링크를 넣는다.
 */
public final class CowatchCoupangPlayLinks {

  /** 주술회전(쿠팡플레이 작품 UUID, 11-17 실측). */
  public static final String TITLE_ID = "84b84af0-277f-4e7f-b936-11c5825c005d";

  private CowatchCoupangPlayLinks() {}

  /** 회차 UUID — 시험용 소문자 UUID, 앞 여덟 자리가 {@code n}의 16진. */
  public static String videoId(long n) {
    return "%08x-7c50-402e-acda-8bf722bf65af".formatted(n);
  }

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
                    + " AND provider = 'COUPANG_PLAY' AND deleted_at IS NULL")
            .param("titleId", cowatchTitleId)
            .query(Long.class)
            .optional()
            .orElseGet(
                () ->
                    cowatchDb
                        .sql(
                            """
                            INSERT INTO cowatch_ott_title
                                (cowatch_title_id, provider, external_id, found_by, attach_order)
                            VALUES (:titleId, 'COUPANG_PLAY', :external, 'MANUAL', 1)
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
            VALUES (:episodeId, 'COUPANG_PLAY', :videoId, :ref, 'AUTO', :runtime)
            """)
        .param("episodeId", episodeId)
        .param("videoId", videoId)
        .param("ref", ref)
        .param("runtime", runtimeSec)
        .update();
  }
}
