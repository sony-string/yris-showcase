package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/** TMDB 다시 받기 {@code {result, summary}} — 번호는 다시 매긴 통산 번호다(§3.5). */
public record TmdbRefreshResponse(CowatchTitleResponse result, Summary summary) {

  public record Summary(List<Integer> added, List<Integer> tmdbMissing, List<Integer> returned) {}
}
