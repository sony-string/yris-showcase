package com.yris.cowatch.discord.dto.api.external.response;

/**
 * 디스코드 서버 초대 링크 {@code {"inviteUrl": "https://discord.gg/..."}}.
 *
 * @param inviteUrl 초대 주소. 어드민이 비워 두었으면 null — 네비에 칸을 그리지 않는다
 */
public record DiscordResponse(String inviteUrl) {}
