package com.yris.admin.tierlist.dto.api.external.response;

import java.util.List;

/** TMDB 포스터 후보. 칸 정의는 {@code TmdbPosterListResult}. */
public record TierTmdbPosterListResponse(List<Poster> posters) {

  /** 후보 하나 — 원본·썸네일 주소와 이름. */
  public record Poster(String url, String thumbnailUrl, String name) {}
}
