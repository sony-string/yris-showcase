package com.yris.admin.cowatchbot.dto.interdomain.command;

/** 시스템 계정 지우기 — 경로 {@code uid} 원문과 세션의 어드민 이름. */
public record DeleteBotAccountCommand(String uid, String actorName) {}
