package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 그룹 정하기 본문 {@code {groupId}} — TMDB 그룹 ID(소문자 16진 24자) 또는 null(풀기).
 *
 * <p>원문 노드로 받는다 — 키가 없으면 Java null(400), JSON null이면 {@code NullNode}(풀기)라 둘이 갈린다.
 */
public record EpisodeGroupRequest(JsonNode groupId) {}
