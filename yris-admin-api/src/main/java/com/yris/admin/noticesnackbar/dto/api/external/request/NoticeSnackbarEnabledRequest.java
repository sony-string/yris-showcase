package com.yris.admin.noticesnackbar.dto.api.external.request;

import tools.jackson.databind.JsonNode;

/** 공지 스낵바 스위치 {@code {enabled}} — 원문 노드로 받아 {@code "true"} 같은 문자열을 400으로 거른다. */
public record NoticeSnackbarEnabledRequest(JsonNode enabled) {}
