package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * 공개 켜기·끄기의 응답(§3.5).
 *
 * @param unselectableEpisodes 켤 때만 — 링크가 없어 방에서 고를 수 없는 회차, 통산 순. 끌 때는 비어 있다
 */
public record PublicationResult(
    CowatchTitleResult result, List<Unselectable> unselectableEpisodes) {

  public PublicationResult {
    unselectableEpisodes = List.copyOf(unselectableEpisodes);
  }

  public PublicationResult withResult(CowatchTitleResult replaced) {
    return new PublicationResult(replaced, unselectableEpisodes);
  }

  /**
   * @param reason {@code NO_LINK}·{@code GONE}
   */
  public record Unselectable(
      long cowatchEpisodeId,
      int cumulativeNumber,
      int seasonNumber,
      int episodeNumber,
      String reason) {}
}
