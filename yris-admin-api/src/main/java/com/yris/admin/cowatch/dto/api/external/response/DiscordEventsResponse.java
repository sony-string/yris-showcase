package com.yris.admin.cowatch.dto.api.external.response;

/** 디스코드 편성 이벤트 스위치 {@code {enabled}}(SPEC-FDH-404 §3) — 조회·변경이 같은 모양이다. */
public record DiscordEventsResponse(boolean enabled) {}
