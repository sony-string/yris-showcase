package com.yris.cowatch.chat.dto.interdomain.result;

import java.util.UUID;

/**
 * 저장된 채팅 한 건과 작성자 닉네임.
 *
 * @param messageId messageId
 * @param userId 작성자
 * @param nickname 닉네임 — 조회 실패 시 null
 * @param nicknameCode 닉네임 식별 코드 — 조회 실패 시 null
 * @param text 정규화된 본문 — 입장 항목이면 null
 * @param requestId 보낸 사람의 {@code x-request-id} — 입장 항목이면 null
 * @param moderation 처리 상태 와이어 값 — 클린챗 배포 전에 저장된 항목·입장 항목이면 null
 * @param kind 메시지 종류 와이어 값 — 일반 채팅 null, 입장 항목 {@code join}
 */
public record ChatMessageResult(
    String messageId,
    UUID userId,
    String nickname,
    String nicknameCode,
    String text,
    String requestId,
    String moderation,
    String kind) {}
