package com.yris.admin.cowatchbot.dto.interdomain.result;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * 최근 기록 — 감독 {@code records}의 순서와 칸 그대로(최신순, 200건 이하). 회차 이름을 붙이지 않는다.
 *
 * @param items 감독을 쓸 수 없으면 빈 목록
 */
public record CowatchBotEventsResult(CowatchBotServerResult botServer, List<Event> items) {

  public CowatchBotEventsResult {
    items = List.copyOf(items);
  }

  /**
   * 기록 한 건.
   *
   * @param occurredAt ISO 문자열 그대로
   * @param detail 감독 {@code detail} 객체 그대로
   */
  public record Event(long seq, String type, String occurredAt, JsonNode detail) {}
}
