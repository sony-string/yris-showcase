package com.yris.admin.cowatch.service;

import java.util.Comparator;

/**
 * (시즌, 화) 한 쌍 — TMDB 원래 번호·자동 번호·같이보기 번호가 모두 이 모양이다(LD-16).
 *
 * <p>순서는 시즌 먼저, 같으면 화다. 같이보기 통산 번호와 「TMDB 순서」가 이 순서다(§5.2).
 */
public record EpisodeNumber(int season, int episode) implements Comparable<EpisodeNumber> {

  static final Comparator<EpisodeNumber> ORDER =
      Comparator.comparingInt(EpisodeNumber::season).thenComparingInt(EpisodeNumber::episode);

  /** 같은 시즌의 다음 화 — 그룹에 없는 회차가 앞 회차에 이어 붙는 번호(SD-35). */
  EpisodeNumber next() {
    return new EpisodeNumber(season, episode + 1);
  }

  @Override
  public int compareTo(EpisodeNumber other) {
    return ORDER.compare(this, other);
  }

  @Override
  public String toString() {
    return season + "x" + episode;
  }
}
