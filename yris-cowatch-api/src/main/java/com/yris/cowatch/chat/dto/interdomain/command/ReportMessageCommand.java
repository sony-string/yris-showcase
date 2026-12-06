package com.yris.cowatch.chat.dto.interdomain.command;

import java.util.UUID;

/**
 * 채팅 메시지 신고.
 *
 * @param roomId 경로의 방
 * @param messageId 경로의 messageId — 형식은 서비스가 본다
 * @param reporterUserId 신고자
 * @param body 요청 본문 그대로, 없으면 null — 형식 위반도 200으로 답해야 해서 컨트롤러가 변환하지 않고 서비스가 읽는다
 */
public record ReportMessageCommand(
    String roomId, String messageId, UUID reporterUserId, String body) {}
