package com.yris.admin.cowatch.dto.api.external.response;

/** 디스코드 초대 링크 {@code {inviteUrl}}(SPEC-FDH-404 §3) — 조회·변경이 같은 모양이고 없으면 null이다. */
public record DiscordInviteResponse(String inviteUrl) {}
