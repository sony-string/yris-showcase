package com.yris.admin.anime.dto.api.external.response;

import java.util.List;

/** TMDB 포스터 목록 응답 — 순서가 곧 계약이다(대표 포스터가 첫 자리, 나머지는 TMDB 순서). */
public record TmdbPostersResponse(List<Poster> posters) {

  public record Poster(
      String filePath, int width, int height, String imageUrl, String thumbnailUrl) {}
}
