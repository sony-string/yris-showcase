package com.yris.admin.banner.dto.interdomain.command;

/** 사진 배너 지우기 — 든 칸에서도 함께 빠진다. */
public record DeleteMainBannerCommand(long bannerId, String actorName) {}
