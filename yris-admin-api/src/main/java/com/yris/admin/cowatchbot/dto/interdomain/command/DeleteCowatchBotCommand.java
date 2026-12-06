package com.yris.admin.cowatchbot.dto.interdomain.command;

/** 지우기 — 경로 {@code botId} 원문과 세션의 어드민 이름. */
public record DeleteCowatchBotCommand(String botId, String actorName) {}
