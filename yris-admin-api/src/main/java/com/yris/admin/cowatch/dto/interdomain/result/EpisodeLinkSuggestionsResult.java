package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * 우리 회차 연결안(§3.5) — 그 우리 작품 회차마다 한 줄, 우리 통산 순.
 *
 * @param rows 우리 회차가 없으면 비어 있다(US-4.5)
 */
public record EpisodeLinkSuggestionsResult(Anime anime, List<Row> rows) {

  public EpisodeLinkSuggestionsResult {
    rows = List.copyOf(rows);
  }

  /**
   * @param registrationTmdbId 철회하지 않은 등록이 없거나 guide_gen 읽기가 실패하면 null
   */
  public record Anime(long animeId, Long registrationTmdbId) {}

  /**
   * @param suggestedCowatchEpisodeId 제안 — {@code usedByCowatchTitleId}가 있으면 null
   * @param currentCowatchEpisodeId 이 작품에 저장된 짝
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
