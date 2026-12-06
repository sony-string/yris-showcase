package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/** 연결안(§3.5) — 그 우리 작품 회차마다 한 줄, 우리 통산 순. */
public record EpisodeLinkSuggestionsResponse(Anime anime, List<Row> rows) {

  /**
   * @param registrationTmdbId 등록이 없거나 철회됐으면 null
   */
  public record Anime(long animeId, Long registrationTmdbId) {}

  /**
   * @param suggestedCowatchEpisodeId 없으면 null
   * @param currentCowatchEpisodeId 이 작품에 저장된 짝, 없으면 null
   * @param usedByCowatchTitleId 다른 같이보기 작품이 쓰면 그 ID
   */
  public record Row(
      long episodeId,
      int absoluteNumber,
      int seasonNumber,
      int episodeNumber,
      Long suggestedCowatchEpisodeId,
      Long currentCowatchEpisodeId,
      Long usedByCowatchTitleId) {}
}
