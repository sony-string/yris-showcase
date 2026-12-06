package com.yris.admin.cowatchschedule.dto.interdomain.command;

/**
 * 운영 편성 취소.
 *
 * @param slotId 경로 원문 — UUID 꼴이 아니면 404 다
 * @param actorName 조작한 어드민 — 세션에서 온 값
 */
public record CancelCowatchScheduleSlotCommand(String slotId, String actorName) {}
