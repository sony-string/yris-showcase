package com.yris.admin.crossdb.cowatch;

import java.util.List;

/**
 * {@code yris_cowatch}에서 코드가 이름으로 짚는 DB 객체 — 제약·인덱스 열둘과 검색 정규화 함수.
 *
 * <p>정본은 형제 cowatch-api 마이그레이션(SPEC-FDH-230-catalog §3.2)이다. 이름이 코드와 DB 두 곳에 있으므로 한 곳에 모으고, 실재는 통합
 * 테스트가 형제 마이그레이션을 적재한 DB에서 본다(SPEC-FDH-230-api 케이스 2). 이름이 갈리면 409 변환이 조용히 500으로 샌다.
 */
public final class CowatchDatabaseNames {

  /** 지우지 않은 작품끼리 TMDB 작품이 겹치지 않는다 → 409 {@code cowatch-title-exists}. */
  public static final String TITLE_TMDB_ID_KEY = "cowatch_title_tmdb_id_key";

  /** 한 작품에 같은 넷플릭스 작품을 두 번 붙이지 않는다 → 409 {@code netflix-title-already-attached}. */
  public static final String NETFLIX_TITLE_TITLE_NETFLIX_KEY =
      "cowatch_netflix_title_title_netflix_key";

  /** 지우지 않은 회차끼리 넷플릭스 회차가 겹치지 않는다 → 409 {@code netflix-episode-in-use}. */
  public static final String EPISODE_NETFLIX_VIDEO_ID_KEY = "cowatch_episode_netflix_video_id_key";

  /** 지우지 않은 회차끼리 우리 회차가 겹치지 않는다 → 409 {@code episode-link-conflict}. */
  public static final String EPISODE_EPISODE_ID_KEY = "cowatch_episode_episode_id_key";

  /** 작품 안 같이보기 (시즌, 화). 번호를 다시 매기는 트랜잭션은 끝까지 미룬다. 겹침은 쓰기 전에 거르므로 걸리면 쓰기 순서 버그라 500으로 둔다. */
  public static final String EPISODE_SEASON_EPISODE_KEY = "cowatch_episode_season_episode_key";

  /** 작품 안 통산 번호. 다시 매기는 트랜잭션은 이 제약을 끝까지 미룬다. 걸리면 500. */
  public static final String EPISODE_CUMULATIVE_NUMBER_KEY =
      "cowatch_episode_cumulative_number_key";

  /**
   * 지우지 않은 TMDB 회차끼리 (작품, TMDB 시즌, TMDB 화)가 겹치지 않는다(LD-16). 대조 키라 넣은 뒤 바뀌지 않으므로 걸리면 병합 버그다 — 500으로
   * 둔다.
   */
  public static final String EPISODE_TMDB_KEY = "cowatch_episode_tmdb_key";

  /** 회차 출처 두 모양(TMDB 회차·직접 추가 회차, SD-37). 팩토리 둘로만 만드므로 걸리면 코드 버그다 — 500. */
  public static final String EPISODE_NUMBER_ORIGIN_CHECK = "cowatch_episode_number_origin_check";

  /** 작품의 그룹 ID·이름은 함께 채우고 비운다(SD-35). 걸리면 코드 버그다 — 500. */
  public static final String TITLE_EPISODE_GROUP_PAIR_CHECK =
      "cowatch_title_episode_group_pair_check";

  /**
   * OTT 안 영상 코드가 회차끼리 겹치지 않는다(provider, video_id) → 쓰는 OTT의 {@code
   * *-episode-in-use}(SPEC-FDH-409-admin §3.4).
   */
  public static final String EPISODE_LINK_VIDEO_ID_KEY = "cowatch_episode_link_video_id_key";

  /** 회차 하나에 OTT마다 링크 행 하나(회차, provider) → 쓰는 OTT의 {@code *-episode-in-use}. */
  public static final String EPISODE_LINK_EPISODE_PROVIDER_KEY =
      "cowatch_episode_link_episode_provider_key";

  /** 지우지 않은 OTT 작품끼리 (작품, provider, 외부 ID)가 겹치지 않는다 → 쓰는 OTT의 {@code *-title-already-attached}. */
  public static final String OTT_TITLE_TITLE_EXTERNAL_KEY = "cowatch_ott_title_title_external_key";

  /** 작품명 검색 정규화 — cowatch-api 조회와 어드민 목록 검색이 함께 부른다. */
  public static final String SEARCH_NORM_FUNCTION = "cowatch_search_norm";

  /** 위 열두 이름 전부 — 실재 검사가 이 목록을 그대로 본다. */
  public static final List<String> CONSTRAINT_NAMES =
      List.of(
          TITLE_TMDB_ID_KEY,
          NETFLIX_TITLE_TITLE_NETFLIX_KEY,
          EPISODE_NETFLIX_VIDEO_ID_KEY,
          EPISODE_EPISODE_ID_KEY,
          EPISODE_SEASON_EPISODE_KEY,
          EPISODE_CUMULATIVE_NUMBER_KEY,
          EPISODE_TMDB_KEY,
          EPISODE_NUMBER_ORIGIN_CHECK,
          TITLE_EPISODE_GROUP_PAIR_CHECK,
          EPISODE_LINK_VIDEO_ID_KEY,
          EPISODE_LINK_EPISODE_PROVIDER_KEY,
          OTT_TITLE_TITLE_EXTERNAL_KEY);

  private CowatchDatabaseNames() {}
}
