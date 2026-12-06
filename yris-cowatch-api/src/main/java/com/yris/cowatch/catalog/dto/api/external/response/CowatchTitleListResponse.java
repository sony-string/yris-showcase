package com.yris.cowatch.catalog.dto.api.external.response;

import com.yris.cowatch.common.catalog.AnimeTitle;
import java.util.List;

/**
 * 작품 목록 한 쪽.
 *
 * <p>가이드 여부 칸은 없다 — 필요한 쪽은 {@code animeId}로 core에서 따로 받는다.
 *
 * @param items 순위, 이름, ID 순. 범위 밖 쪽이면 빈 목록
 * @param page 요청한 쪽 번호
 * @param size 한 쪽의 작품 수 — 서버 고정 20
 * @param total 조건에 맞는 작품 수
 */
public record CowatchTitleListResponse(List<Item> items, int page, int size, long total) {

  /**
   * 목록의 작품 하나.
   *
   * @param cowatchTitleId 같이보기 작품 ID
   * @param animeId 이은 우리 작품 ID, 없으면 null
   * @param title TMDB 작품명
   * @param coverAssetUrl 목록용 포스터(16:9) CDN 절대 주소, 없으면 null — 로비 방 카드의 {@code anime.coverAssetUrl}과
   *     같은 그림
   */
  public record Item(long cowatchTitleId, Long animeId, AnimeTitle title, String coverAssetUrl) {}
}
