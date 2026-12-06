package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * 그 작품의 TMDB 에피소드 그룹 후보(#28) — 저장하지 않는다(SD-35).
 *
 * @param selectedGroupId 지금 고른 그룹, 없으면 null
 * @param groups TMDB 순서. 그룹이 없으면 빈 목록
 */
public record TmdbEpisodeGroupsResult(String selectedGroupId, List<Group> groups) {

  public TmdbEpisodeGroupsResult {
    groups = List.copyOf(groups);
  }

  /**
   * 그룹 하나.
   *
   * @param type TMDB 그룹 종류 1~7, 없으면 0
   * @param unusableReason 쓸 수 없으면 {@code MIXED_SPECIALS}·{@code DUPLICATE_EPISODE}·{@code
   *     NO_MAIN_EPISODES}, 쓸 수 있으면 null
   * @param seasons 매길 시즌과 화수(방영 전 포함). 쓸 수 없으면 빈 목록
   * @param ungroupedCount 저장된 TMDB 회차 중 그룹에 없는 수
   */
  public record Group(
      String groupId,
      String name,
      int type,
      boolean usable,
      String unusableReason,
      List<Season> seasons,
      int ungroupedCount) {

    public Group {
      seasons = List.copyOf(seasons);
    }
  }

  public record Season(int seasonNumber, int episodeCount) {}
}
