package com.yris.admin.noticesnackbar.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 공지 스낵바 켜기·끄기.
 *
 * @param enabled 본문 원문 — 불리언이어야 한다. 키가 없으면 null
 * @param actorName 조작한 어드민 — 세션에서 온 값
 */
public record ChangeNoticeSnackbarEnabledCommand(JsonNode enabled, String actorName) {}
