package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/** TMDB 다시 받기의 응답 — 번호는 다시 매긴 통산 번호다(§3.5). */
public record TmdbRefreshResult(CowatchTitleResult result, Summary summary) {

  public TmdbRefreshResult withResult(CowatchTitleResult replaced) {
    return new TmdbRefreshResult(replaced, summary);
  }

  public record Summary(List<Integer> added, List<Integer> tmdbMissing, List<Integer> returned) {

    public Summary {
      added = List.copyOf(added);
      tmdbMissing = List.copyOf(tmdbMissing);
      returned = List.copyOf(returned);
    }
  }
}
