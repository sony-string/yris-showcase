package com.yris.admin.cowatchbot.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * {@code POST /v1/cowatch-bots} 본문 — 고른 시스템 계정과 방 설정(ARCH-FDH-336 §5 ①). 형식 검사는 서비스가 JSON 타입 그대로
 * 한다.
 *
 * <p>{@link #toString()}에 값을 싣지 않는다.
 */
public record CowatchBotCreateRequest(JsonNode accountUid, JsonNode settings) {

  @Override
  public String toString() {
    return "CowatchBotCreateRequest[accountUid=***, settings=***]";
  }
}
