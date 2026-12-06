package com.yris.admin.cowatch.dto.interdomain.command;

/** TMDB 다시 받기. */
public record RefreshTmdbCommand(long cowatchTitleId, String actorName) {}
