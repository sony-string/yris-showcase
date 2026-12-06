package com.yris.admin.tierlist.dto.interdomain.result;

import java.util.List;

/** 티어표 한 쪽 — 최신순. */
public record TierBoardPageResult(List<TierBoardResult> boards, long total) {

  public TierBoardPageResult {
    boards = List.copyOf(boards);
  }
}
