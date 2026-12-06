package com.yris.admin.cowatch.dto.api.external.response;

import java.time.LocalDate;
import java.util.List;

/** 저장 전 회차 표(§3.5). 제목·방영일·분·초는 null 가능. */
public record TmdbPreviewResponse(
    List<Episode> episodes, int upcomingSkipped, int specialsSkipped) {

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
