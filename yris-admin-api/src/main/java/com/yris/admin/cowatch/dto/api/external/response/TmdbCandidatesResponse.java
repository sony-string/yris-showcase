package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/** TMDB 후보 검색(§3.5). {@code wikidataStatus}는 {@code OK}·{@code FAILED}. */
public record TmdbCandidatesResponse(List<Item> items, String wikidataStatus) {

  /**
   * @param kind {@code TV}·{@code MOVIE}
   * @param title null 없음 — 비면 원제, 둘 다 비면 {@code TMDB <tmdbId>}
   * @param originalTitle null 없음 — 비면 이름, 둘 다 비면 {@code TMDB <tmdbId>}
   * @param firstAirDate TV 첫 방영일, 영화 {@code release_date}. 없으면 null
   * @param savedCowatchTitleId 같은 종류·번호로 저장된 지우지 않은 작품이면 그 ID
   */
  public record Item(
      long tmdbId,
      String kind,
      String title,
      String originalTitle,
      String firstAirDate,
      List<Long> netflixTitleIds,
      Long savedCowatchTitleId) {}
}
