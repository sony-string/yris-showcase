package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 러닝타임 수정.
 *
 * @param runtimeSec 본문 원문 — 1 이상 정수 또는 JSON null. 키가 없으면 Java null이다(400)
 */
public record UpdateRuntimeCommand(
    long cowatchTitleId, long cowatchEpisodeId, JsonNode runtimeSec, String actorName) {}
