package com.yris.admin.anime.dto.interdomain.result;

import java.util.List;

/**
 * 작품 관리 목록 한 묶음(SPEC-FDH-135-list-api §3).
 *
 * @param nextCursor 다음 묶음을 부를 커서. 마지막 묶음이면 {@code null}
 */
public record AnimeManagePageResult(List<Item> items, Long nextCursor) {

  public AnimeManagePageResult {
    items = List.copyOf(items);
  }

  /**
   * @param incompleteReasons 결손 사유 슬러그 — 없으면 빈 목록
   */
  public record Item(
      long animeId, String displayTitle, List<String> incompleteReasons, boolean withdrawn) {

    public Item {
      incompleteReasons = List.copyOf(incompleteReasons);
    }
  }
}
