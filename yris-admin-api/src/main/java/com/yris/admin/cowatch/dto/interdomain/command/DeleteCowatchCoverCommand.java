package com.yris.admin.cowatch.dto.interdomain.command;

/** 커버 지우기 — 키만 비운다. */
public record DeleteCowatchCoverCommand(long cowatchTitleId, String actorName) {}
