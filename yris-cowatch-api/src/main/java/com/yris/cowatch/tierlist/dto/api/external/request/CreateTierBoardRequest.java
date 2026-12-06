package com.yris.cowatch.tierlist.dto.api.external.request;

import jakarta.validation.constraints.NotNull;

/**
 * 티어표 만들기. 제목 길이(코드 포인트)는 서비스가 본다 — {@code @Size}는 이모지 하나를 두 글자로 센다.
 *
 * @param title 제목
 */
public record CreateTierBoardRequest(@NotNull String title) {}
