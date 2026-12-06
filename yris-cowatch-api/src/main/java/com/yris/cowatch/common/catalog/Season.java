package com.yris.cowatch.common.catalog;

import java.util.List;

/**
 * TMDB 시즌 하나.
 *
 * @param number TMDB 시즌 번호
 * @param episodes 화 순서
 */
public record Season(int number, List<Episode> episodes) {

  public Season {
    episodes = List.copyOf(episodes);
  }
}
