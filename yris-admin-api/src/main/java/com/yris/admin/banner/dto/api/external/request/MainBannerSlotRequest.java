package com.yris.admin.banner.dto.api.external.request;

import java.util.List;

/** 칸 순서 통째 교체 {@code {bannerIds}} — 배열 순서가 곧 칸 순서다. 빈 배열은 칸 비우기다. */
public record MainBannerSlotRequest(List<Long> bannerIds) {}
