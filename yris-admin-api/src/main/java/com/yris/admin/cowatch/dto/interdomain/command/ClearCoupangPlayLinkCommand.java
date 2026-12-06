package com.yris.admin.cowatch.dto.interdomain.command;

/** 쿠팡플레이 링크 떼기(cowatch-extension#66). */
public record ClearCoupangPlayLinkCommand(
    long cowatchTitleId, long cowatchEpisodeId, String actorName) {}
