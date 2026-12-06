package com.yris.admin.cowatchbot.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * {@code PUT /v1/cowatch-bots/{botId}/settings} 본문 — 방 설정과 적용 시점. {@code applyMode}는 없음·null 도
 * 받는다(꺼진 봇이거나 서버 기본 {@code NEXT_ROUND}).
 *
 * <p>{@link #toString()}에 값을 싣지 않는다.
 */
public record CowatchBotSettingsRequest(JsonNode settings, JsonNode applyMode) {

  @Override
  public String toString() {
    return "CowatchBotSettingsRequest[settings=***, applyMode=***]";
  }
}
