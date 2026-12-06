package com.yris.cowatch.chat.dto.interdomain.command;

import java.util.UUID;

/**
 * 채팅 방 설정 저장.
 *
 * @param roomId 방
 * @param userId 바꾸는 사용자 — 그 방 지금 방장이어야 한다
 * @param joinNotice 입장 알림 켬
 */
public record UpdateChatRoomSettingCommand(String roomId, UUID userId, boolean joinNotice) {}
