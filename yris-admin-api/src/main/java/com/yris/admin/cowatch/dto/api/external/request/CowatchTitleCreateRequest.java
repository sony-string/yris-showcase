package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 작품 추가 본문 {@code {tmdbId, kind}} — {@code tmdbId}는 1 이상 정수, {@code kind}는 {@code TV}·{@code
 * MOVIE}(없거나 null이면 {@code TV}, SD-32).
 *
 * <p>원문 노드로 받는다. {@code Long}으로 받으면 Jackson이 {@code 1.5}·{@code "12"}를 조용히 정수로 바꾼다 — 검증은 service가
 * 진다. {@code kind}도 같다 — 열거로 받으면 {@code 1}·{@code "ANIME"}이 Jackson 오류로 다른 모양의 400이 된다.
 */
public record CowatchTitleCreateRequest(JsonNode tmdbId, JsonNode kind) {}
