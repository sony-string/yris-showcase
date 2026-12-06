package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/**
 * TMDB 배경 목록(#27) — 언어 없는 배경, 대표 배경이 첫 자리(ARCH §5.1 예시). 없으면 {@code backdrops: []}.
 *
 * @param backdrops 첫 장이 기본 포스터 원본
 */
public record TmdbBackdropsResponse(List<Backdrop> backdrops) {

  /**
   * @param filePath TMDB {@code file_path}
   * @param imageUrl TMDB 이미지 CDN 원본({@code original}) 주소
   * @param thumbnailUrl TMDB 이미지 CDN 폭 300({@code w300}) 주소
   */
  public record Backdrop(
      String filePath, int width, int height, String imageUrl, String thumbnailUrl) {}
}
