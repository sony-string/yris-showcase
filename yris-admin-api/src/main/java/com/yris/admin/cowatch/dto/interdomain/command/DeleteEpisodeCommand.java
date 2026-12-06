package com.yris.admin.cowatch.dto.interdomain.command;

/** 직접 추가한 회차 지우기(#32). */
public record DeleteEpisodeCommand(long cowatchTitleId, long cowatchEpisodeId, String actorName) {}
