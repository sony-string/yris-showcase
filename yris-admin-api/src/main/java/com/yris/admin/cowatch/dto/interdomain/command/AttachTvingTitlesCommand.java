package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * TVING 붙이기(T3) — 미리보기에 쓴 모은 결과를 그대로 올린다(SPEC-FDH-409-admin §3.2 {@code TvingTitlesRequest}).
 *
 * @param titles 본문 원문 — 작품마다 {@code {collected, version, startCowatchEpisodeId}}
 * @param extensionVersion 어드민 확장 버전 — 이력에 남는다
 */
public record AttachTvingTitlesCommand(
    long cowatchTitleId, JsonNode titles, String extensionVersion, String actorName) {}
