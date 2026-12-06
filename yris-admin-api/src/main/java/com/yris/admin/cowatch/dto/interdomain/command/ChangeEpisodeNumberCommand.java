package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 번호 고치기·되돌리기(#30).
 *
 * @param seasonNumber 본문 원문 — 1 이상 정수, 또는 둘 다 JSON null(자동 번호로 되돌리기). 키가 없으면 Java null이다(400)
 */
public record ChangeEpisodeNumberCommand(
    long cowatchTitleId,
    long cowatchEpisodeId,
    JsonNode seasonNumber,
    JsonNode episodeNumber,
    String actorName) {}
