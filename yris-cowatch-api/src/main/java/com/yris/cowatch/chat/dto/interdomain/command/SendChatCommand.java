package com.yris.cowatch.chat.dto.interdomain.command;

import com.yris.cowatch.common.usage.UsageContext;
import java.util.UUID;

/**
 * 채팅 전송 한 건. 작성자·방은 연결과 목적지에서 정하고 본문의 다른 필드는 무시한다.
 *
 * @param roomId 목적지의 방
 * @param userId 연결의 사용자
 * @param sessionId 거부·실패를 통지할 STOMP 세션
 * @param requestId request ID({@code x-request-id}) — 검증 전이라 null일 수 있다
 * @param text 정규화 전 본문 — 본문에 문자열 {@code text}가 없었으면 null
 * @param kind 본문의 메시지 종류 와이어 값 — 없거나 JSON null이면 null, 문자열이 아니면 그 JSON 표기(어느 종류와도 같지 않아 거부된다).
 *     해석·검증은 서비스 몫이다
 * @param clientIp 연결의 클라이언트 IP — 도배 거부 로그에만 쓰고 저장하지 않는다. 모르면 null
 * @param usage 연결의 이용 사건 기록 문맥 — 새 항목 저장 사건에만 쓴다. 문자열 표기에서 방문자 번호는 가려진다
 */
public record SendChatCommand(
    String roomId,
    UUID userId,
    String sessionId,
    String requestId,
    String text,
    String kind,
    String clientIp,
    UsageContext usage) {}
