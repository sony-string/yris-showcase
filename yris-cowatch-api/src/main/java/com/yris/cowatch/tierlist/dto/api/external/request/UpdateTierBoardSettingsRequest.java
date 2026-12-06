package com.yris.cowatch.tierlist.dto.api.external.request;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 티어표 비공개·잠금 바꾸기 — 안 보낸 값은 그대로 둔다.
 *
 * @param isPrivate 목록에 주소를 내지 않을지
 * @param isLocked 주인까지 모두의 이동을 막을지
 */
public record UpdateTierBoardSettingsRequest(
    @JsonProperty("isPrivate") Boolean isPrivate, @JsonProperty("isLocked") Boolean isLocked) {}
