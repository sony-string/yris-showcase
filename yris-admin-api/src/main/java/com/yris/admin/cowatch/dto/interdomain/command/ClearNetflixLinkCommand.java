package com.yris.admin.cowatch.dto.interdomain.command;

/** 링크 떼기. */
public record ClearNetflixLinkCommand(
    long cowatchTitleId, long cowatchEpisodeId, String actorName) {}
