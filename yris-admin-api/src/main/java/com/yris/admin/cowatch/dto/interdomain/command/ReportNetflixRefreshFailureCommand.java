package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 넷플릭스 다시 수집 실패 보고 — 어드민 확장이 붙은 작품을 모으다 실패했다(SD-8, LD-10).
 *
 * @param code {@code netflix-unavailable}·{@code netflix-changed}·{@code collect-timeout}·{@code
 *     netflix-input-rejected}
 * @param reason {@code netflix-input-rejected}일 때만 — {@code NOT_FOUND}·{@code NOT_TITLE}·{@code
 *     MOVIE}·{@code NOT_AVAILABLE}
 * @param netflixTitleId 본문 원문 — 실패한 붙은 작품. {@code collect-timeout}이면 null이어도 된다
 * @param extensionVersion 어드민 확장 버전 — 이력에 남는다
 */
public record ReportNetflixRefreshFailureCommand(
    long cowatchTitleId,
    String code,
    String reason,
    JsonNode netflixTitleId,
    String extensionVersion,
    String actorName) {}
