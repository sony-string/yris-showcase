package com.yris.cowatch.common.event;

import java.time.Instant;
import java.util.UUID;

/**
 * 새 참여가 생겼다 — 입장이 "새 참여"일 때만 한 번 낸다. 생성자의 참여는 생성 요청이 기록하고 이 사건을 내지 않는다({@link RoomCreated}가 대표).
 *
 * @param roomId 방
 * @param userId 참여자
 * @param at 첫 입장 시각
 * @param systemAccount 참여자가 시스템 계정(봇)인지 — 입장 요청 토큰으로 판정한다
 */
public record RoomJoined(String roomId, UUID userId, Instant at, boolean systemAccount) {}
