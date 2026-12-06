package com.yris.admin.cowatch.dto.interdomain.query;

import tools.jackson.databind.JsonNode;

/**
 * 미리 모으기 — 쓰지 않는다.
 *
 * @param collected 본문 원문 {@code CollectedTitle} — 형식은 service가 본다
 * @param extensionVersion 어드민 확장 버전
 */
public record NetflixPreviewQuery(
    long cowatchTitleId, JsonNode collected, String extensionVersion) {}
