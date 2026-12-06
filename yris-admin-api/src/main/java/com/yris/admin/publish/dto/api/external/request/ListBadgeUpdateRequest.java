package com.yris.admin.publish.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 목록 강조 변경의 바디 {@code {listBadge}} — {@code "new"}·{@code "update"} 또는 {@code null}(강조 끄기).
 *
 * <p>원문 노드로 받는다. 키가 없으면 Java {@code null}, JSON {@code null}이면 {@code NullNode}라 둘이 갈린다 — 키 누락은
 * 거절이고 {@code null}은 끄기라서 문자열로 받으면 그 구분이 사라진다. 어휘 판정은 service가 진다.
 *
 * @param listBadge 요청된 강조 원문
 */
public record ListBadgeUpdateRequest(JsonNode listBadge) {}
