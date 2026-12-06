package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 넷플릭스 작품 붙이고 끼우기 — 미리 모으기 때 어드민 확장이 모은 결과를 그대로 올린다(LD-3).
 *
 * @param collected 본문 원문 {@code CollectedTitle} — 형식은 service가 본다. 키가 없으면 null
 * @param foundBy {@code WIKIDATA}·{@code MANUAL} — 받은 값 그대로 저장한다
 * @param extensionVersion 어드민 확장 버전 — 이력에 남는다
 */
public record AttachNetflixTitleCommand(
    long cowatchTitleId,
    JsonNode collected,
    String foundBy,
    String extensionVersion,
    String actorName) {}
