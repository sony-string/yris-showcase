package com.yris.admin.cowatchschedule.dto.interdomain.command;

import tools.jackson.databind.JsonNode;

/**
 * 운영 편성 넣기 — 본문 원문과 행위자(세션).
 *
 * @param body 요청 본문 원문 — JSON 타입 검사는 서비스가 한다
 * @param actorName 조작한 어드민 — 세션에서 온 값
 */
public record CreateCowatchScheduleSlotCommand(JsonNode body, String actorName) {}
