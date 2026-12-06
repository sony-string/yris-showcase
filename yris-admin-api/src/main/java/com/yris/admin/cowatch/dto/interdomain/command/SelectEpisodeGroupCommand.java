package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * TMDB 에피소드 그룹 정하기·풀기(#29).
 *
 * @param groupId 본문 원문 — 그룹 ID 문자열 또는 JSON null(풀기). 키가 없으면 Java null이다(400)
 */
public record SelectEpisodeGroupCommand(long cowatchTitleId, JsonNode groupId, String actorName) {}
