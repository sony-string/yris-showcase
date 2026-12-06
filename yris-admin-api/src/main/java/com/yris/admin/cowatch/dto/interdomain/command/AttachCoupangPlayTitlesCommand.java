package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 쿠팡플레이 붙이기 — 미리보기에 쓴 모은 결과를 그대로 올린다(cowatch-extension#66).
 *
 * @param titles 본문 원문 — 작품마다 {@code {collected, startCowatchEpisodeId}}
 * @param extensionVersion 어드민 확장 버전 — 이력에 남는다
 */
public record AttachCoupangPlayTitlesCommand(
    long cowatchTitleId, JsonNode titles, String extensionVersion, String actorName) {}
