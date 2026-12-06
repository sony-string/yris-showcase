package com.yris.admin.banner.dto.api.external.response;

/** 칸 안 한 자리 — 순서와 배너 한 건. */
public record MainBannerSlotEntryResponse(int position, MainBannerResponse banner) {}
