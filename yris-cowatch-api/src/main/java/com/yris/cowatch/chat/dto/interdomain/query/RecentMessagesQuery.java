package com.yris.cowatch.chat.dto.interdomain.query;

import java.util.UUID;

/**
 * 최근 대화 조회.
 *
 * @param roomId 방
 * @param userId 조회하는 사용자 — 이 방 참여자여야 한다
 */
public record RecentMessagesQuery(String roomId, UUID userId) {}
