package com.yris.admin.nicknameai.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 닉네임 AI 기준값 변경 — 세 칸은 본문 원문이다. 키가 없으면 null.
 *
 * @param actorName 저장한 어드민 — 세션에서 온 값
 */
public record ChangeNicknameAiThresholdsCommand(
    JsonNode inappropriate, JsonNode political, JsonNode impersonation, String actorName) {}
