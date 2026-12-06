package com.yris.admin.cowatch.dto.interdomain.command;

/** 작품 삭제 — 비공개만(SD-11). */
public record DeleteCowatchTitleCommand(long cowatchTitleId, String actorName) {}
