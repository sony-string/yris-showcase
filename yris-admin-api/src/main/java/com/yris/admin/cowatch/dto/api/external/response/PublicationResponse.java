package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/** 공개 {@code {result, unselectableEpisodes}}(§3.5) — 켤 때만 목록이 찬다. */
public record PublicationResponse(
    CowatchTitleResponse result, List<UnselectableEpisode> unselectableEpisodes) {

  /**
   * @param reason {@code NO_LINK}·{@code GONE}
   */
  public record UnselectableEpisode(
      long cowatchEpisodeId,
      int cumulativeNumber,
      int seasonNumber,
      int episodeNumber,
      String reason) {}
}
