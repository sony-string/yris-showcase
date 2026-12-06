package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * 끼우기 본문 {@code {collected, foundBy, extensionVersion}} — 미리 모은 결과를 그대로 올린다(LD-3).
 *
 * @param collected 원문 노드 — 검증은 service가 진다
 * @param foundBy {@code WIKIDATA}·{@code MANUAL} — 받은 값 그대로 저장한다(SC-5)
 */
public record NetflixAttachRequest(JsonNode collected, String foundBy, String extensionVersion) {}
