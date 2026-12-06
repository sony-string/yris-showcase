package com.yris.cowatch.tierlist.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 드래그 표시 한 건.
 *
 * @param boardId 목적지의 티어표
 * @param sessionId 보낸 STOMP 세션
 * @param body 본문 JSON — 검증 전, 없으면 null
 */
public record TierDragCommand(String boardId, String sessionId, JsonNode body) {}
