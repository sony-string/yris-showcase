package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * TMDB 후보 검색(§3.5) — TV·영화를 한 목록에 섞는다(SD-33).
 *
 * @param wikidataStatus {@code OK}·{@code FAILED} — 실패면 짝이 전부 비어 있다(SD-17)
 */
public record TmdbCandidatesResult(List<Item> items, String wikidataStatus) {

  public TmdbCandidatesResult {
    items = List.copyOf(items);
  }

  /**
   * @param kind {@code TV}·{@code MOVIE} — 저장 여부·미리보기·저장은 (종류, 번호)로 구분한다(SD-32)
   * @param title TMDB ko-KR 이름(영화는 {@code title}) — null 없음. 비면 원제, 둘 다 비면 {@code TMDB
   *     <tmdbId>}(§2)
   * @param originalTitle TMDB 원제 — null 없음. 비면 이름, 둘 다 비면 {@code TMDB <tmdbId>}(§2)
   * @param firstAirDate {@code YYYY-MM-DD} — TV 첫 방영일, 영화 {@code release_date}. 없으면 null
   * @param netflixTitleIds Wikidata 짝 — 참고값
   * @param savedCowatchTitleId 같은 종류·번호로 저장된 지우지 않은 작품이면 그 ID
   */
  public record Item(
      long tmdbId,
      String kind,
      String title,
      String originalTitle,
      String firstAirDate,
      List<Long> netflixTitleIds,
      Long savedCowatchTitleId) {

    public Item {
      netflixTitleIds = List.copyOf(netflixTitleIds);
    }
  }
}
