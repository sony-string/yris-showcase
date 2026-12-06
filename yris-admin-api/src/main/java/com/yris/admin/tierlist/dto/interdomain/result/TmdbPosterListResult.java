package com.yris.admin.tierlist.dto.interdomain.result;

import java.util.List;

/** TMDB 포스터 후보 — 섞은 순서 그대로다. */
public record TmdbPosterListResult(List<Poster> posters) {

  public TmdbPosterListResult {
    posters = List.copyOf(posters);
  }

  /**
   * 후보 하나.
   *
   * @param url 원본 크기 주소 — 어드민 화면이 받아 자른다
   * @param thumbnailUrl 고르기 격자용 작은 주소
   * @param name TMDB 제목 → 원제 → {@code TMDB <id>}
   */
  public record Poster(String url, String thumbnailUrl, String name) {}
}
