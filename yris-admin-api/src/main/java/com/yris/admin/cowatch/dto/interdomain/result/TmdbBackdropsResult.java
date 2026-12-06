package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * TMDB 배경 목록(#27, SD-34·ARCH LD-12) — 언어 없는 배경만, TMDB 순서, 대표 배경이 첫 자리. 첫 장이 기본 포스터 원본이다.
 *
 * @param backdrops 없으면 빈 목록
 */
public record TmdbBackdropsResult(List<Backdrop> backdrops) {

  public TmdbBackdropsResult {
    backdrops = List.copyOf(backdrops);
  }

  /**
   * 배경 한 장 — 칸은 전부 null이 아니다.
   *
   * @param filePath TMDB {@code file_path}
   * @param width TMDB 값(px)
   * @param height TMDB 값(px)
   * @param imageUrl 원본 주소 — 화면이 받아 잘라 올린다(LD-11)
   * @param thumbnailUrl 폭 300 주소 — 갤러리 썸네일
   */
  public record Backdrop(
      String filePath, int width, int height, String imageUrl, String thumbnailUrl) {}
}
