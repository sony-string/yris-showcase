package com.yris.admin.anime.dto.interdomain.result;

import java.util.List;

/**
 * TMDB 포스터 목록 — 언어 표기 없는 시리즈 포스터, 대표 포스터가 첫 자리다(스토리 결정 SD-4). 첫 장이 화면이 만드는 기본 커버의 원본이다.
 *
 * @param posters 비어 있으면 등록 설정이 없거나 고를 포스터가 없다
 */
public record TmdbPostersResult(List<Poster> posters) {

  public TmdbPostersResult {
    posters = List.copyOf(posters);
  }

  /**
   * @param imageUrl TMDB 이미지 CDN 원본 주소 — 화면이 받아 2:3으로 자른다
   * @param thumbnailUrl 고르기 격자용 {@code w342} 주소
   */
  public record Poster(
      String filePath, int width, int height, String imageUrl, String thumbnailUrl) {}
}
