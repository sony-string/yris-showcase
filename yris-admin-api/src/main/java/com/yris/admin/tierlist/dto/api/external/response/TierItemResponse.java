package com.yris.admin.tierlist.dto.api.external.response;

import java.time.Instant;

/** 작품 풀 항목 하나 — 목록·추가·고치기 공통. 칸 정의는 {@code TierItemResult}. */
public record TierItemResponse(
    long id,
    String title,
    String posterUrl,
    Long animeId,
    String animeTitle,
    String status,
    int sortOrder,
    Instant createdAt,
    Integer firstAiredYear,
    Integer firstAiredQuarter,
    Integer popularity) {}
