package com.yris.admin.cowatch.dto.interdomain.query;

import tools.jackson.databind.JsonNode;

/**
 * TVING 미리보기(T2) — 쓰지 않는다. 본문은 붙이기(T3)와 같다.
 *
 * @param titles 본문 원문
 */
public record TvingPreviewQuery(long cowatchTitleId, JsonNode titles, String extensionVersion) {}
