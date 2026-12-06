package com.yris.admin.tierlist.dto.api.external.response;

import java.time.Instant;

/** 티어표 하나 — 목록·제목 바꾸기 공통. 칸 정의는 {@code TierBoardResult}. */
public record TierBoardResponse(
    String boardId, String title, int commentCount, Instant createdAt) {}
