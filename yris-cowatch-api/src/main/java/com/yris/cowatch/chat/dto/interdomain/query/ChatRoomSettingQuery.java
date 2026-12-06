package com.yris.cowatch.chat.dto.interdomain.query;

import java.util.UUID;

/**
 * 채팅 방 설정 조회.
 *
 * @param roomId 방
 * @param userId 조회하는 사용자 — 그 방 참여자여야 한다
 */
public record ChatRoomSettingQuery(String roomId, UUID userId) {}
