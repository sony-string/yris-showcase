package com.yris.admin.cowatch.service;

import com.yris.admin.crossdb.cowatch.entity.TitleKind;

/**
 * TMDB 작품 하나를 가리키는 (종류, 번호) 짝(SD-32).
 *
 * <p>TMDB는 TV와 영화에 번호를 따로 매긴다 — 번호만으로 짝을 지으면 저장 여부·Wikidata 짝이 다른 종류의 작품과 섞인다(12429).
 */
public record TmdbTitleKey(TitleKind kind, long tmdbId) {

  public static TmdbTitleKey tv(long tmdbId) {
    return new TmdbTitleKey(TitleKind.TV, tmdbId);
  }

  public static TmdbTitleKey movie(long tmdbId) {
    return new TmdbTitleKey(TitleKind.MOVIE, tmdbId);
  }
}
