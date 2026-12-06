package com.yris.admin.review.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 검수 목록 — 탭 스트립·축 바의 모수와 최대 경계.
 *
 * <p>경계 축은 최대값 하나로 내린다. 물질화된 경계는 언제나 1부터 이어지는 한 구간이라 배열은 중간 결손의 여지만 남기고 초장편에서 원소가 회차 수만큼 는다 — 화면이
 * 1부터 최대값까지를 그린다.
 *
 * @param maxBoundary 요청 언어에서 물질화된 최대 경계. 뷰가 하나도 없으면 {@code null}
 * @param items 지정 경계·언어의 행 — 블록 종류의 계약 순서
 */
public record ReviewQueueResponse(Integer maxBoundary, List<Item> items) {

  /**
   * 목록 한 줄.
   *
   * @param viewKey 콜론 4튜플 — 상세·조작이 이 값을 그대로 쓴다
   * @param blockType 블록 종류
   * @param status 뷰 상태
   * @param signalCount 켜진 위험 신호 수 — 탭 배지 값이다. 자문·원어 축은 세지 않는다
   * @param isBatchApprovable 확인 체크 없이 일괄 승인에 묶을 수 있는가 — 서버 판정값이라 화면이 다시 계산하지 않는다
   * @param rebuildPending 사실 교정·공개 회차 변경으로 다음 잡에서 다시 만들어질 뷰인가 — 표시일 뿐 승인을 막지 않는다
   * @param rebuildPendingAt 그 기록 시각. 다시 만들어질 예정이 아니면 {@code null}
   * @param rebuildPendingOrigin 다시 만들어질 까닭 — {@code fact}·{@code reveal}·{@code both}. 예정이 아니면
   *     {@code null}
   * @param revisitView 대표 판이 사람 수정본인 뷰가 공개 회차 기록에 잡혔거나 잡이 그 대표 판을 붙든 채 남겨 다시 만든 판을 비교해 골라야 하는가 —
   *     신호·승인 판정에는 들지 않는다
   */
  public record Item(
      String viewKey,
      String blockType,
      String status,
      int signalCount,
      boolean isBatchApprovable,
      boolean rebuildPending,
      Instant rebuildPendingAt,
      String rebuildPendingOrigin,
      boolean revisitView) {}
}
