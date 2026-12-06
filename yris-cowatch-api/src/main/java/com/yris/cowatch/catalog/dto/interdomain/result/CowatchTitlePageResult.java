package com.yris.cowatch.catalog.dto.interdomain.result;

import com.yris.cowatch.common.catalog.AnimeTitle;
import java.util.List;

/**
 * 공개 작품 한 쪽.
 *
 * @param items 순위, 이름, ID 순. 범위 밖 쪽이면 빈 목록
 * @param page 요청한 쪽 번호
 * @param size 한 쪽의 작품 수 — 서버 고정
 * @param total 조건에 맞는 작품 수
 */
public record CowatchTitlePageResult(List<Item> items, int page, int size, long total) {

  /**
   * 목록의 작품 하나.
   *
   * @param cowatchTitleId 같이보기 작품 ID
   * @param animeId 이은 우리 작품 ID, 없으면 null
   * @param title TMDB 작품명
   * @param coverAssetUrl 목록용 포스터(16:9) CDN 절대 주소 — 빈 로비 작품 진열대가 그린다. 없으면 null
   */
  public record Item(long cowatchTitleId, Long animeId, AnimeTitle title, String coverAssetUrl) {}
}
