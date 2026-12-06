package com.yris.admin.cowatch.service;

import java.util.List;

/**
 * 이력 {@code action} 어휘(§3.7) — 소문자와 점. {@code target_type}은 {@code cowatch_title}이다.
 *
 * <p>이력 조회의 {@code action} 거르기가 이 목록 밖의 값을 400으로 막는다(케이스 148).
 */
public final class CowatchAuditActions {

  public static final String TARGET_TYPE = "cowatch_title";

  public static final String CREATE = "cowatch_title.create";
  public static final String TMDB_REFRESH = "cowatch_title.tmdb_refresh";
  public static final String RUNTIME_UPDATE = "cowatch_title.runtime_update";
  public static final String NETFLIX_ATTACH = "cowatch_title.netflix_attach";
  public static final String NETFLIX_REFRESH = "cowatch_title.netflix_refresh";
  public static final String NETFLIX_DETACH = "cowatch_title.netflix_detach";
  public static final String LINK_SET = "cowatch_title.link_set";
  public static final String LINK_CLEAR = "cowatch_title.link_clear";
  public static final String EPISODE_LINKS_UPDATE = "cowatch_title.episode_links_update";
  public static final String COVER_UPLOAD = "cowatch_title.cover_upload";
  public static final String COVER_DELETE = "cowatch_title.cover_delete";
  public static final String BANNER_UPLOAD = "cowatch_title.banner_upload";
  public static final String BANNER_DELETE = "cowatch_title.banner_delete";
  public static final String PUBLISH = "cowatch_title.publish";
  public static final String UNPUBLISH = "cowatch_title.unpublish";
  public static final String DELETE = "cowatch_title.delete";
  public static final String EPISODE_GROUP_UPDATE = "cowatch_title.episode_group_update";
  public static final String EPISODE_NUMBER_UPDATE = "cowatch_title.episode_number_update";
  public static final String EPISODE_ADD = "cowatch_title.episode_add";
  public static final String EPISODE_DELETE = "cowatch_title.episode_delete";
  public static final String AUTO_REFRESH_ON = "cowatch_title.auto_refresh_on";
  public static final String AUTO_REFRESH_OFF = "cowatch_title.auto_refresh_off";
  public static final String TVING_ATTACH = "cowatch_title.tving_attach";
  public static final String TVING_REFRESH = "cowatch_title.tving_refresh";
  public static final String TVING_DETACH = "cowatch_title.tving_detach";
  public static final String COUPANG_PLAY_ATTACH = "cowatch_title.coupang_play_attach";
  public static final String COUPANG_PLAY_REFRESH = "cowatch_title.coupang_play_refresh";
  public static final String COUPANG_PLAY_DETACH = "cowatch_title.coupang_play_detach";

  public static final List<String> ALL =
      List.of(
          CREATE,
          TMDB_REFRESH,
          RUNTIME_UPDATE,
          NETFLIX_ATTACH,
          NETFLIX_REFRESH,
          NETFLIX_DETACH,
          LINK_SET,
          LINK_CLEAR,
          EPISODE_LINKS_UPDATE,
          COVER_UPLOAD,
          COVER_DELETE,
          BANNER_UPLOAD,
          BANNER_DELETE,
          PUBLISH,
          UNPUBLISH,
          DELETE,
          EPISODE_GROUP_UPDATE,
          EPISODE_NUMBER_UPDATE,
          EPISODE_ADD,
          EPISODE_DELETE,
          AUTO_REFRESH_ON,
          AUTO_REFRESH_OFF,
          TVING_ATTACH,
          TVING_REFRESH,
          TVING_DETACH,
          COUPANG_PLAY_ATTACH,
          COUPANG_PLAY_REFRESH,
          COUPANG_PLAY_DETACH);

  private CowatchAuditActions() {}
}
