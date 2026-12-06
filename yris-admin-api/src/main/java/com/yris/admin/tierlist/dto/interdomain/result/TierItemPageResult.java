package com.yris.admin.tierlist.dto.interdomain.result;

import java.util.List;

/**
 * 작품 풀 한 쪽.
 *
 * @param total 상태·검색어를 모두 건 개수
 * @param counts 검색어만 건 상태별 개수 — 상태 거르기 칸의 숫자다
 */
public record TierItemPageResult(List<TierItemResult> items, long total, Counts counts) {

  public TierItemPageResult {
    items = List.copyOf(items);
  }

  /** DELETED를 뺀 상태별 개수 — {@code all = active + archived}. */
  public record Counts(long all, long active, long archived) {}
}
