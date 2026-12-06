package com.yris.admin.noticesnackbar.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 공지 스낵바 문구·주소 저장.
 *
 * @param message 본문 원문 — 문자열이어야 한다. 키가 없으면 null
 * @param url 본문 원문 — 문자열이어야 한다. 키가 없으면 null
 * @param actorName 조작한 어드민 — 세션에서 온 값
 */
public record SaveNoticeSnackbarCommand(JsonNode message, JsonNode url, String actorName) {}
