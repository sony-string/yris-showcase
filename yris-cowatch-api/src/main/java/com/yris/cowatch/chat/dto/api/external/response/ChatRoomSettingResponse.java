package com.yris.cowatch.chat.dto.api.external.response;

/**
 * 채팅 방 설정 {@code {"joinNotice": true}}.
 *
 * @param joinNotice 입장 알림 켬
 */
public record ChatRoomSettingResponse(boolean joinNotice) {}
