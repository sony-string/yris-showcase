package com.yris.admin.cowatch.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/** 같이보기 변경 이력 한 페이지(§3.5). */
public record CowatchHistoryPageResult(List<Item> items, int page, int size, long totalCount) {

  public CowatchHistoryPageResult {
    items = List.copyOf(items);
  }

  /**
   * @param cowatchTitleId 작품 추가 첫 저장 실패면 null
   * @param detailJson JSON 객체 원문 — 없으면 null
   */
  public record Item(
      long id,
      Instant createdAt,
      String actorName,
      String action,
      Long cowatchTitleId,
      String targetLabel,
      String detailJson) {}
}
