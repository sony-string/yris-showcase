package com.yris.cowatch.common.room;

import java.util.UUID;

/**
 * 스냅샷을 받는 사람 — 참여자에게만 싣는다.
 *
 * @param userId 받는 사용자
 * @param isHost 방장인지
 */
public record RoomMe(UUID userId, boolean isHost) {}
