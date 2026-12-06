package com.yris.admin.cowatchbot.dto.api.external.response;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** {@code GET /v1/cowatch-bots/{botId}/events} 200 — 감독 기록 순서·칸 그대로. */
public record CowatchBotEventListResponse(CowatchBotServerResponse botServer, List<Event> items) {

  /** 기록 한 건 — {@code detail}은 감독 객체 그대로. */
  public record Event(long seq, String type, String occurredAt, JsonNode detail) {}
}
