package com.yris.admin.cowatch.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/**
 * TVING 링크 직접 넣기 본문 {@code {videoId, ownerTvingTitleId, runtimeSec, openingSec, recapSec, version,
 * extensionVersion}} (SPEC-FDH-409-admin §3.2).
 *
 * <p>칸은 원문 노드로 받는다. {@code ownerTvingTitleId}는 키가 없거나 null이면 「소속 작품 없음」이다. {@code version}은 영화
 * 판({@code SUB}·{@code DUB}, FDH-409 SD-41)이고 TV 작품은 키가 없거나 null이다.
 */
public record TvingLinkRequest(
    JsonNode videoId,
    JsonNode ownerTvingTitleId,
    JsonNode runtimeSec,
    JsonNode openingSec,
    JsonNode recapSec,
    JsonNode version,
    String extensionVersion) {}
