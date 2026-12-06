package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 러닝타임 수정 본문 {@code {runtimeSec}} — 1 이상 정수 또는 null(TMDB 값으로 되돌림).
 *
 * <p>원문 노드로 받는다 — 키가 없으면 Java null, JSON null이면 {@code NullNode}라 둘이 갈린다. 소수는 정수 변환에 맡기지 않고
 * 400이다(§8).
 */
public record RuntimeUpdateRequest(JsonNode runtimeSec) {}
