package com.yris.admin.guiderequest.dto.api.external.response;

import java.time.Instant;

/** 가이드 요청 목록 한 줄 — 작품 하나에 모인 요청 수. */
public record GuideRequestRowResponse(
    long animeId,
    String titleKo,
    String coverAssetUrl,
    String guideStatus,
    long totalCount,
    long memberCount,
    long visitorCount,
    Instant lastRequestedAt) {}
