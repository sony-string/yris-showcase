package com.yris.admin.character.dto.interdomain.command;

import java.util.UUID;

/**
 * 반영 대기 등장인물 결정 하나의 취소.
 *
 * @param animeId 경로의 작품 — 다른 작품의 명령은 없는 것으로 다룬다
 * @param commandId 취소할 명령
 * @param reason 취소 사유 — 필수다. 결정을 거두는 일도 활동 기록에 이유가 남아야 한다
 * @param actorName 세션의 어드민 이름
 */
public record CancelCharacterDecisionCommand(
    long animeId, UUID commandId, String reason, String actorName) {}
