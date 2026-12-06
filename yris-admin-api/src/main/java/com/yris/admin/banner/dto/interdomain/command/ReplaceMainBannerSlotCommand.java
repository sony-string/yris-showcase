package com.yris.admin.banner.dto.interdomain.command;

import java.util.List;

/** 칸 하나의 순서 통째 교체. 언어·기기·배너 목록 모두 검증 전 원문이다. */
public record ReplaceMainBannerSlotCommand(
    String lang, String device, List<Long> bannerIds, String actorName) {}
