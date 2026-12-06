package com.yris.admin.cowatchbot.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 시스템 계정 만들기 — 본문 원문(JSON 그대로)과 세션의 어드민 이름. 형식 검사는 서비스가 한다(SPEC-FDH-336-admin-be §3.2).
 *
 * <p>{@link #toString()}에 본문을 싣지 않는다.
 */
public record CreateBotAccountCommand(JsonNode body, String actorName) {

  @Override
  public String toString() {
    return "CreateBotAccountCommand[body=***, actorName=%s]".formatted(actorName);
  }
}
