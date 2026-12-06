package com.yris.admin.cowatch.dto.interdomain.command;

/** TVING 링크 떼기(T7). */
public record ClearTvingLinkCommand(long cowatchTitleId, long cowatchEpisodeId, String actorName) {}
