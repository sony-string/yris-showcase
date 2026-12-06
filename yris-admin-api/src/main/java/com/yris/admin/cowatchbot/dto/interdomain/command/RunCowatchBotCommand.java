package com.yris.admin.cowatchbot.dto.interdomain.command;

/** 실행 — 경로 {@code botId} 원문과 세션의 어드민 이름. 본문 칸은 읽지 않는다(ARCH-FDH-336 LD-8). */
public record RunCowatchBotCommand(String botId, String actorName) {}
