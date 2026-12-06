package com.yris.admin.review.dto.interdomain.result;

import java.util.List;

/**
 * 사실 하나의 사용처 — 그 사실이 쓰인 뷰 전부와 출처를 알 수 없는 같은 블록 뷰.
 *
 * @param items 쓰인 뷰 — 경계 오름차순, 영어 먼저
 * @param unknownViews 출처를 알 수 없는 같은 블록·경계 ≥ 회차 뷰
 */
public record FactUsageResult(List<Item> items, List<UnknownView> unknownViews) {

  public FactUsageResult {
    items = items == null ? List.of() : List.copyOf(items);
    unknownViews = unknownViews == null ? List.of() : List.copyOf(unknownViews);
  }

  /**
   * 쓰인 뷰 하나.
   *
   * @param viewKey 뷰의 콜론 4튜플
   * @param boundary 경계 회차
   * @param lang 언어
   * @param blockType 뷰의 블록
   * @param status 뷰 상태
   * @param adminEdited 사람이 직접 고친 판인가
   * @param useKinds 쓰임 종류
   * @param factPaths 그 뷰가 쓴 사실 안 경로
   */
  public record Item(
      String viewKey,
      int boundary,
      String lang,
      String blockType,
      String status,
      boolean adminEdited,
      List<String> useKinds,
      List<String> factPaths) {}

  /**
   * 출처를 알 수 없는 뷰 하나.
   *
   * @param viewKey 뷰의 콜론 4튜플
   * @param status 뷰 상태
   */
  public record UnknownView(String viewKey, String status) {}
}
