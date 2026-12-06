package com.yris.cowatch.tierlist.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * @param isPrivate 저장한 비공개 값
 * @param isLocked 저장한 잠금 값
 */
public record TierBoardSettingsResponse(
    @JsonProperty("isPrivate") boolean isPrivate, @JsonProperty("isLocked") boolean isLocked) {}
