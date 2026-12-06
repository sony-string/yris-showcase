package com.yris.admin.cowatchbot.dto.interdomain.command;

/** 중지 — 경로 {@code botId} 원문과 세션의 어드민 이름. */
public record StopCowatchBotCommand(String botId, String actorName) {}
