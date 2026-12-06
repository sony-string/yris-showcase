package com.yris.admin.review.service;

import java.util.Comparator;
import java.util.List;

/**
 * 목록 행의 블록 종류 정렬 — 계약이 열거한 10종의 순서, 그 밖은 슬러그 사전순으로 뒤에.
 *
 * <p>서버가 정렬을 확정하는 것은 탭 스트립이 «무엇부터 그릴 것인가»를 다시 정하지 않게 하려는 것이다. 어휘 밖 슬러그를 거절하지 않고 뒤로 보내는 것은 열거값 내성이다
 * — 계약이 블록을 하나 더해도 목록이 서야 한다.
 */
final class BlockTypeOrder {

  /** 계약이 열거한 블록 10종 — 이 순서가 화면의 탭 순서다. */
  private static final List<String> CONTRACT_ORDER =
      List.of(
          "episode-summary",
          "character-graph",
          "season-summary",
          "clue-board",
          "timeline",
          "music-releases",
          "world-memo",
          "battle-record",
          "deduction-board",
          "ability-table");

  static final Comparator<String> COMPARATOR =
      Comparator.comparingInt(BlockTypeOrder::rank).thenComparing(Comparator.naturalOrder());

  private BlockTypeOrder() {}

  /** 계약 순서 — 정렬을 SQL에서 하는 자리가 같은 순서를 배열로 넘긴다. */
  static List<String> contractOrder() {
    return CONTRACT_ORDER;
  }

  private static int rank(String blockType) {
    int index = CONTRACT_ORDER.indexOf(blockType);
    return index < 0 ? CONTRACT_ORDER.size() : index;
  }
}
