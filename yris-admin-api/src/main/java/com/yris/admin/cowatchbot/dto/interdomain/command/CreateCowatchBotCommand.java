package com.yris.admin.cowatchbot.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 봇 추가 — 고른 시스템 계정 {@code accountUid}와 설정 원문(JSON 그대로), 세션의 어드민 이름.
 *
 * <p>{@link #toString()}에 본문 값을 싣지 않는다.
 */
public record CreateCowatchBotCommand(JsonNode accountUid, JsonNode settings, String actorName) {

  @Override
  public String toString() {
    return "CreateCowatchBotCommand[accountUid=***, settings=***, actorName=%s]"
        .formatted(actorName);
  }
}
