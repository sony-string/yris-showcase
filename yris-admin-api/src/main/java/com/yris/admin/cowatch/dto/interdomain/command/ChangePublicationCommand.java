package com.yris.admin.cowatch.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 공개 켜기·끄기.
 *
 * @param published 본문 원문 — 불리언이어야 한다. 키가 없으면 null
 */
public record ChangePublicationCommand(long cowatchTitleId, JsonNode published, String actorName) {}
