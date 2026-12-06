package com.yris.admin.publish.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 목록 강조 변경 — 작품의 강조 칸 하나만 바꾼다.
 *
 * <p>바디 원문을 그대로 나른다. 키 누락(Java {@code null})과 강조 끄기(JSON {@code null})를 service가 가려야 하기 때문이다.
 *
 * @param animeId 대상 작품
 * @param listBadge 바디 원문 — {@code "new"}·{@code "update"} 또는 JSON {@code null}. 키가 없으면 Java {@code
 *     null}이다(400)
 */
public record UpdateListBadgeCommand(long animeId, JsonNode listBadge) {}
