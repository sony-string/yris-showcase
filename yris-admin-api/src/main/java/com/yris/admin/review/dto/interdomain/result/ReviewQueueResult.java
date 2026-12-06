package com.yris.admin.review.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/**
 * 검수 목록 — 최대 경계와 행.
 *
 * @param maxBoundary 요청 언어의 최대 경계. 뷰가 하나도 없으면 {@code null}
 * @param items 지정 경계·언어의 행 — 블록 종류의 계약 순서
 */
public record ReviewQueueResult(Integer maxBoundary, List<Item> items) {

  public ReviewQueueResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 목록 한 줄.
   *
   * @param viewKey 콜론 4튜플
   * @param blockType 블록 종류
   * @param status 뷰 상태
   * @param signalCount 켜진 위험 신호 수
   * @param batchApprovable 확인 체크 없이 일괄 승인에 묶을 수 있는가
   * @param rebuildPending 사실 교정·공개 회차 변경으로 다음 잡에서 다시 만들어질 뷰인가 — 표시일 뿐 승인 재료가 아니다
   * @param rebuildPendingAt 그 기록 시각. 다시 만들어질 예정이 아니면 {@code null}
   * @param rebuildPendingOrigin 다시 만들어질 까닭 — {@code fact}·{@code reveal}·{@code both}. 예정이 아니면
   *     {@code null}
   * @param revisitView 대표 판이 사람 수정본인 뷰가 공개 회차 기록에 잡혔거나 잡이 그 대표 판을 붙든 채 남겨 다시 만든 판을 비교해 골라야 하는가 —
   *     신호·승인 재료가 아니다
   */
  public record Item(
      String viewKey,
      String blockType,
      String status,
      int signalCount,
      boolean batchApprovable,
      boolean rebuildPending,
      Instant rebuildPendingAt,
      String rebuildPendingOrigin,
      boolean revisitView) {}
}
