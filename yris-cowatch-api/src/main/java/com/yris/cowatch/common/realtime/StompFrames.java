package com.yris.cowatch.common.realtime;

import java.security.Principal;
import java.util.UUID;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;

/**
 * 인터셉터·핸들러가 프레임에서 사용자·연결을 꺼내는 한 곳 — 헤더 이름을 곳곳에 흩지 않는다.
 *
 * <p>사용자는 접속 인증이 세션에 둔 Principal(이름 = userId)이고, 연결은 스프링 STOMP 세션 id(connectionId)다.
 */
public final class StompFrames {

  private StompFrames() {}

  /**
   * @return 접속 인증을 통과한 연결의 사용자. 인증 전 프레임이면 null
   */
  public static UUID userId(Message<?> message) {
    Principal user = SimpMessageHeaderAccessor.getUser(message.getHeaders());
    return user == null ? null : UUID.fromString(user.getName());
  }

  /**
   * @return connectionId(스프링 STOMP 세션 id). 없으면 null
   */
  public static String sessionId(Message<?> message) {
    return SimpMessageHeaderAccessor.getSessionId(message.getHeaders());
  }
}
