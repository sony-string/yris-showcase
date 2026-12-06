package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/**
 * TMDB 에피소드 그룹 후보 — 모양은 ARCH §5.1 예시, 값은 SPEC §5.6.
 *
 * @param selectedGroupId 지금 고른 그룹, 없으면 null
 */
public record TmdbEpisodeGroupsResponse(String selectedGroupId, List<Group> groups) {

  /**
   * @param unusableReason 쓸 수 있으면 null
   * @param seasons 쓸 수 없으면 빈 목록
   */
  public record Group(
      String groupId,
      String name,
      int type,
      boolean usable,
      String unusableReason,
      List<Season> seasons,
      int ungroupedCount) {}

  public record Season(int seasonNumber, int episodeCount) {}
}
