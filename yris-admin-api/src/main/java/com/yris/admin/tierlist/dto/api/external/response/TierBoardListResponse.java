package com.yris.admin.tierlist.dto.api.external.response;

import java.util.List;

/** 티어표 한 쪽 — 최신순. */
public record TierBoardListResponse(List<TierBoardResponse> boards, long total) {}
