package com.yris.cowatch.tierlist.dto.api.external.request;

import jakarta.validation.constraints.NotNull;

/**
 * 티어표 제목 바꾸기.
 *
 * @param title 새 제목
 */
public record UpdateTierBoardRequest(@NotNull String title) {}
