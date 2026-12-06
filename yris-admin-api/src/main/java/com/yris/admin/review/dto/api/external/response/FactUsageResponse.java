package com.yris.admin.review.dto.api.external.response;

import java.util.List;

/**
 * 사실 하나의 사용처 — 쓰인 뷰와 출처를 알 수 없는 같은 블록 뷰.
 *
 * @param items 쓰인 뷰 — 경계 오름차순, 영어 먼저
 * @param unknownViews 출처를 알 수 없는 뷰
 */
public record FactUsageResponse(List<Item> items, List<UnknownView> unknownViews) {

  /** 쓰인 뷰 하나. */
  public record Item(
      String viewKey,
      int boundary,
      String lang,
      String blockType,
      String status,
      boolean adminEdited,
      List<String> useKinds,
      List<String> factPaths) {}

  /** 출처를 알 수 없는 뷰 하나. */
  public record UnknownView(String viewKey, String status) {}
}
