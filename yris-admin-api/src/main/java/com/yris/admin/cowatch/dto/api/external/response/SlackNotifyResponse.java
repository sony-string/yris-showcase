package com.yris.admin.cowatch.dto.api.external.response;

/** 같이보기 Slack 알림 스위치 {@code {enabled}}(SPEC-FDH-300 §3) — 조회·변경이 같은 모양이다. */
public record SlackNotifyResponse(boolean enabled) {}
