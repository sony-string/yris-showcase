package com.yris.cowatch.common.web;

import com.yris.cowatch.common.exception.ErrorCode;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ProblemDetail;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.stereotype.Component;

/**
 * STOMP 거부를 보낸 세션 하나의 {@code /user/queue/errors}로 통지한다 — 방 담당이 제공하는 헬퍼다.
 *
 * <p>사용자 단위가 아니라 세션 단위로 보낸다. 같은 사용자의 다른 기기에 남의 거부가 뜨지 않게 하기 위해서다. 실시간 연결 기반의 인터셉터(수신 속도·목적지·구독 판정)와
 * 채팅이 함께 쓴다.
 */
@Component
public class StompErrors {

  private final SimpMessageSendingOperations messaging;

  public StompErrors(SimpMessageSendingOperations messaging) {
    this.messaging = messaging;
  }

  /**
   * 오류 종류를 계약 형식으로 통지한다 — 보낸 목적지와 {@code x-request-id}를 되돌려 준다.
   *
   * @param sessionId STOMP 세션 id
   * @param errorCode 오류 종류
   * @param destination 거부한 프레임의 목적지
   * @param requestId 보낸 {@code x-request-id}. 없었으면 null 그대로 싣는다
   */
  public void sendToSession(
      String sessionId, ErrorCode errorCode, String destination, String requestId) {
    ProblemDetail problem = errorCode.toProblemDetail(null);
    problem.setProperty("destination", destination);
    problem.setProperty("requestId", requestId);
    sendToSession(sessionId, problem);
  }

  /**
   * 오류를 통지한다.
   *
   * @param sessionId STOMP 세션 id
   * @param problem 본문 — {@code type}·{@code title}·{@code status}·{@code detail}에 확장 필드(예: {@code
   *     destination}·{@code requestId})를 펼쳐 싣는다. 값이 없는 필드는 null로 싣는다
   */
  public void sendToSession(String sessionId, ProblemDetail problem) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("type", problem.getType().toString());
    body.put("title", problem.getTitle());
    body.put("status", problem.getStatus());
    body.put("detail", problem.getDetail());
    if (problem.getProperties() != null) {
      body.putAll(problem.getProperties());
    }
    sendBody(sessionId, body);
  }

  /**
   * 정해진 모양의 본문을 그대로 통지한다 — 티어표 이동 거절({@code {"type", "itemId"}})처럼 ProblemDetail이 아닌 계약용이다.
   *
   * @param sessionId STOMP 세션 id
   * @param body 본문 — 앱 공용 JSON 매퍼로 바꾼다
   */
  public void sendBody(String sessionId, Object body) {
    SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
    headers.setSessionId(sessionId);
    headers.setLeaveMutable(true);
    messaging.convertAndSendToUser(sessionId, "/queue/errors", body, headers.getMessageHeaders());
  }
}
