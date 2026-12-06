package com.yris.admin.cowatchbot.dto.interdomain.result;

import java.util.List;

/**
 * 목록 — 감독이 준 순서 그대로.
 *
 * @param runningCount {@code items} 중 {@code OPENING}·{@code RUNNING} 수 — 감독을 쓸 수 없으면 null
 * @param items 감독을 쓸 수 없으면 빈 목록
 */
public record CowatchBotListResult(
    CowatchBotServerResult botServer, Integer runningCount, List<CowatchBotSummaryResult> items) {

  public CowatchBotListResult {
    items = List.copyOf(items);
  }
}
