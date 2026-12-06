package com.yris.admin.cowatch.dto.interdomain.result;

import java.time.LocalDate;
import java.util.List;

/** 저장 전 회차 표(§3.5) — 쓰지 않는다. */
public record TmdbPreviewResult(List<Episode> episodes, int upcomingSkipped, int specialsSkipped) {

  public TmdbPreviewResult {
    episodes = List.copyOf(episodes);
  }

  public record Episode(
      int cumulativeNumber,
      int seasonNumber,
      int episodeNumber,
      String titleKo,
      String titleEn,
      LocalDate airDate,
      Integer tmdbRuntimeMin,
      Integer runtimeSec) {}
}
