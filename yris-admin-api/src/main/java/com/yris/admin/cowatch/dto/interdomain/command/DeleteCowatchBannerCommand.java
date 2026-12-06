package com.yris.admin.cowatch.dto.interdomain.command;

/** 배너용 포스터 지우기 — 배너 키만 비운다. */
public record DeleteCowatchBannerCommand(long cowatchTitleId, String actorName) {}
