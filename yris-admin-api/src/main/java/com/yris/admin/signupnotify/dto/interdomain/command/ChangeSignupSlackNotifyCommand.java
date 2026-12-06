package com.yris.admin.signupnotify.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 회원가입 Slack 알림 스위치 켜기·끄기.
 *
 * @param enabled 본문 원문 — 불리언이어야 한다. 키가 없으면 null
 */
public record ChangeSignupSlackNotifyCommand(JsonNode enabled) {}
