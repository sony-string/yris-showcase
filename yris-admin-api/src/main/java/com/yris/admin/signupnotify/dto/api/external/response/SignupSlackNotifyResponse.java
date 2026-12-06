package com.yris.admin.signupnotify.dto.api.external.response;

/** 회원가입 Slack 알림 스위치 {@code {enabled}}(SPEC-FDH-300 §3) — 조회·변경이 같은 모양이다. */
public record SignupSlackNotifyResponse(boolean enabled) {}
