package com.yris.cowatch.chat.dto.api.external.response;

/**
 * 최근 대화의 메시지 한 건.
 *
 * @param messageId messageId — 실시간 수신과 합칠 때의 키
 * @param sender 작성자
 * @param text 본문 — 입장 항목이면 null
 * @param requestId 보낸 사람의 {@code x-request-id} — 보낸 기기가 전송 중 표시를 확정하는 데 쓴다. 입장 항목이면 null
 * @param moderation 처리 상태 — 저장된 값 그대로({@code clean}·{@code profanity}). 클린챗 배포 전에 저장된 항목·입장 항목이면
 *     null
 * @param kind 메시지 종류 — 일반 채팅 null, 입장 항목 {@code join}
 */
public record ChatMessageResponse(
    String messageId,
    ChatSenderResponse sender,
    String text,
    String requestId,
    String moderation,
    String kind) {}
