package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.usage.UsageContext;
import java.util.Map;
import java.util.UUID;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;

/**
 * 연결의 부가 정보 — 핸드셰이크가 넣은 {@code clientIp}·{@code userAgent}와 접속 인증이 넣은 {@code x-client}.
 *
 * <p>채팅 로그 요건처럼 다른 도메인이 쓰지만, 이 값들은 A 소유 로그에서는 가린다. 스팬 태그로 싣지 않는다.
 *
 * @param clientIp 프록시 헤더를 오른쪽부터 읽은 첫 공인 주소, 없으면 소켓의 원격 주소
 * @param userAgent 핸드셰이크의 {@code User-Agent}(256자까지)
 * @param xClient 접속 헤더 {@code x-client}(64자 이하·인쇄 가능한 ASCII일 때만)
 */
public record ConnectionInfo(String clientIp, String userAgent, String xClient) {

  /** 세션 속성 이름 — 클라이언트 IP. */
  public static final String CLIENT_IP = "clientIp";

  /** 세션 속성 이름 — User-Agent. */
  public static final String USER_AGENT = "userAgent";

  /** 세션 속성 이름 — {@code x-client} 헤더 값. */
  public static final String X_CLIENT = "xClient";

  /** 세션 속성 이름 — CONNECT가 실은 방문자 번호({@link UUID}). 기록 거부 연결에는 두지 않는다. */
  public static final String VISITOR_ID = "visitorId";

  /**
   * 세션 속성 이름 — 핸드셰이크 {@code Sec-GPC} 또는 CONNECT {@code X-Yris-No-Track}의 기록 거부({@link Boolean}).
   */
  public static final String OPTED_OUT = "usageOptedOut";

  /** 세션 속성 이름 — 핸드셰이크 {@code Origin}으로 판정한 출처({@code web}·{@code extension}). */
  public static final String USAGE_CLIENT = "usageClient";

  /** 세션 속성 이름 — CONNECT 토큰이 시스템 계정인지({@link Boolean}). 받아들인 연결에는 늘 둔다. */
  public static final String SYSTEM_ACCOUNT = "systemAccount";

  /** 세션 속성 이름 — CONNECT 토큰이 비회원인지({@link Boolean}). 받아들인 연결에는 늘 둔다. */
  public static final String GUEST = "guest";

  private static final ConnectionInfo EMPTY = new ConnectionInfo(null, null, null);

  /**
   * @param message 인바운드 프레임
   * @return 세션 속성의 값. 없는 값은 null
   */
  public static ConnectionInfo from(Message<?> message) {
    return from(SimpMessageHeaderAccessor.getSessionAttributes(message.getHeaders()));
  }

  /**
   * @param attributes STOMP 세션 속성(핸들러의 {@code simpSessionAttributes} 헤더)
   * @return 세션 속성의 값. 없는 값은 null
   */
  public static ConnectionInfo from(Map<String, Object> attributes) {
    if (attributes == null) {
      return EMPTY;
    }
    return new ConnectionInfo(
        text(attributes.get(CLIENT_IP)),
        text(attributes.get(USER_AGENT)),
        text(attributes.get(X_CLIENT)));
  }

  /**
   * @param attributes STOMP 세션 속성
   * @return 연결의 이용 사건 기록 문맥. 속성이 없거나 타입이 맞지 않는 값은 없는 것으로 본다
   */
  public static UsageContext usage(Map<String, Object> attributes) {
    if (attributes == null) {
      return UsageContext.NONE;
    }
    return new UsageContext(
        attributes.get(VISITOR_ID) instanceof UUID visitorId ? visitorId : null,
        Boolean.TRUE.equals(attributes.get(OPTED_OUT)),
        text(attributes.get(USAGE_CLIENT)),
        Boolean.TRUE.equals(attributes.get(SYSTEM_ACCOUNT)),
        Boolean.TRUE.equals(attributes.get(GUEST)));
  }

  private static String text(Object value) {
    return value instanceof String string ? string : null;
  }
}
