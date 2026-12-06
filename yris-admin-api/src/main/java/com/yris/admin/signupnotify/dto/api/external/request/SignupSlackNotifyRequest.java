package com.yris.admin.signupnotify.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/** 회원가입 Slack 알림 본문 {@code {enabled}} — 불리언. 원문 노드로 받아 {@code "yes"}·{@code "true"}를 400으로 거른다. */
public record SignupSlackNotifyRequest(JsonNode enabled) {}
