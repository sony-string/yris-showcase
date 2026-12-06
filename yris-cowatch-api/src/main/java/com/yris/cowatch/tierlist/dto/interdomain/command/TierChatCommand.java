package com.yris.cowatch.tierlist.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 채팅 한 줄 보내기.
 *
 * @param boardId 티어표
 * @param sessionId 보낸 STOMP 세션
 * @param body 본문 JSON — 없으면 null
 */
public record TierChatCommand(String boardId, String sessionId, JsonNode body) {}
