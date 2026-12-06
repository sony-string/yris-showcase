package com.yris.core.banner.dto.api.external.response;

import java.util.List;

/** {@code GET /v1/main-banners} 응답. */
public record MainBannerResponse(boolean spotlightOn, List<MainBannerItemResponse> items) {}
