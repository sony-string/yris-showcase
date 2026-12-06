package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.exception.CommonErrorCode;
import com.yris.cowatch.common.exception.ErrorCode;
import com.yris.cowatch.common.profile.GuestArrivals;
import com.yris.cowatch.common.security.AccessTokenVerifier;
import com.yris.cowatch.common.security.VerifiedAccessToken;
import com.yris.cowatch.common.usage.NoTrack;
import com.yris.cowatch.common.usage.UsageClients;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.common.usage.VisitorIds;
import java.security.Principal;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.core.Ordered;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * 접속 인증(AUTH) — CONNECT에서만 돈다.
 *
 * <ol>
 *   <li>{@code Authorization: Bearer <액세스 토큰>}을 토큰 검증기로 확인한다. 없거나 접두가 없거나 검증에 실패하면 {@code
 *       unauthenticated}
 *   <li>클라이언트 송신 하트비트가 1~10000ms 밖이면(헤더 없음 = 0) {@code heartbeat-required} — 0이면 서버의 끊김 감지가 통째로 꺼진다
 *   <li>{@code x-client}가 64자 이하·인쇄 가능한 ASCII면 세션 속성에 넣고, 아니면 넣지 않는다
 *   <li>토큰이 시스템 계정인지를 세션 속성 {@code systemAccount}에, 비회원인지를 {@code guest}에 넣는다 — 기록 거부와 따로, 늘 넣는다
 *   <li>{@code X-Yris-No-Track: 1}이면 기록 거부를 세션 속성에 넣는다. 거부가 아니면(핸드셰이크 {@code Sec-GPC} 포함) {@code
 *       X-Yris-Visitor-Id}가 형식에 맞을 때 방문자 번호를 넣는다 — 이용 사건 기록에만 쓴다
 *   <li>Principal(이름 = userId)을 두고 로컬 표에 등록한다(연결 시각 = 주입 시계). 핸드셰이크 출처가 {@code web}이면 채팅 전용 연결, 그
 *       밖(출처 없음 포함)은 확장 연결로 적는다
 *   <li>이 서버의 같은 사용자 연결이 상한을 넘으면 가장 이른 연결을 1008 {@code too-many-connections}로 닫는다
 * </ol>
 *
 * <p>STOMP 1.2 클라이언트는 명령 {@code STOMP}로 접속한다 — 명령이 아니라 메시지 타입(CONNECT)으로 가려 두 명령을 함께 검증한다. 연결
 * 수립·거부는 운영 로그 없이 지표로만 센다. 받아들인 연결은 이용 사건 {@code connect}를 남긴다. 비회원 연결만은 예외로, 이름을 비회원 명부에 남기고 접속
 * IP·User-Agent를 실은 운영 기록을 한 줄 쓴다({@link GuestArrivals}).
 *
 * <p>티어표 엔드포인트로 들어온 세션({@link TierSessions#isTier})은 위 순서를 타지 않는다 — {@link #connectTier}가 토큰 없이 방문자
 * 번호로 받는다.
 */
@Component
public class ConnectAuthInterceptor implements ChannelInterceptor, Ordered {

  /** 클라이언트 송신 하트비트 상한 — 서버의 끊김 감지(약 40초)를 지키는 계약 값이다. */
  static final long MAX_CLIENT_HEARTBEAT = 10_000;

  private static final String BEARER = "Bearer ";
  private static final int X_CLIENT_MAX = 64;

  /** 티어표 세션의 표시 이름 CONNECT 헤더 — 이벤트 {@code by}에만 쓴다. */
  static final String DISPLAY_NAME = "x-display-name";

  /** 표시 이름 상한(코드 포인트). 넘으면 자른다. */
  static final int DISPLAY_NAME_MAX = 20;

  /** 티어표 세션 Principal 이름의 접두 — 뒤는 무작위 32자리 16진수다. */
  static final String TIER_PRINCIPAL_PREFIX = "tier-";

  private final AccessTokenVerifier tokens;
  private final LocalSessionRegistry registry;
  private final SocketTable sockets;
  private final SessionCloser closer;
  private final RealtimeMetrics metrics;
  private final RealtimeProperties properties;
  private final Clock clock;
  private final RoomNotices notices;
  private final UsageEventRecorder usageEvents;
  private final TierSessions tierSessions;
  private final GuestArrivals guestArrivals;

  public ConnectAuthInterceptor(
      AccessTokenVerifier tokens,
      LocalSessionRegistry registry,
      SocketTable sockets,
      SessionCloser closer,
      RealtimeMetrics metrics,
      RealtimeProperties properties,
      Clock clock,
      RoomNotices notices,
      UsageEventRecorder usageEvents,
      TierSessions tierSessions,
      GuestArrivals guestArrivals) {
    this.tokens = tokens;
    this.registry = registry;
    this.sockets = sockets;
    this.closer = closer;
    this.metrics = metrics;
    this.properties = properties;
    this.clock = clock;
    this.notices = notices;
    this.usageEvents = usageEvents;
    this.tierSessions = tierSessions;
    this.guestArrivals = guestArrivals;
  }

  @Override
  public int getOrder() {
    return InterceptorOrder.AUTH;
  }

  @Override
  public Message<?> preSend(Message<?> message, MessageChannel channel) {
    if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.CONNECT) {
      return message;
    }
    StompHeaderAccessor frame =
        MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
    if (frame == null) {
      return message;
    }
    String sessionId = frame.getSessionId();
    if (sockets.isClosing(sessionId)) {
      // 거부한 CONNECT 뒤에 이미 해석돼 줄 서 있던 CONNECT다 — 다시 거부 ERROR를 보내지 않는다.
      metrics.dropped("closing");
      return null;
    }
    if (TierSessions.isTier(frame.getSessionAttributes())) {
      return connectTier(message, frame, sessionId);
    }
    VerifiedAccessToken verified = authenticate(frame.getFirstNativeHeader("Authorization"));
    if (verified == null) {
      return reject(sessionId, CommonErrorCode.UNAUTHENTICATED);
    }
    UUID userId = verified.userId();
    long clientSends = frame.getHeartbeat()[0];
    if (clientSends < 1 || clientSends > MAX_CLIENT_HEARTBEAT) {
      return reject(sessionId, RealtimeErrorCode.HEARTBEAT_REQUIRED);
    }
    Map<String, Object> attributes = frame.getSessionAttributes();
    String xClient = frame.getFirstNativeHeader("x-client");
    if (attributes != null && isValidClient(xClient)) {
      attributes.put(ConnectionInfo.X_CLIENT, xClient);
    }
    if (attributes != null) {
      attributes.put(ConnectionInfo.SYSTEM_ACCOUNT, verified.systemAccount());
      attributes.put(ConnectionInfo.GUEST, verified.guest());
      putUsage(frame, attributes);
    }
    frame.setUser(new UserPrincipal(userId.toString()));
    boolean chatOnly =
        attributes != null && UsageClients.WEB.equals(attributes.get(ConnectionInfo.USAGE_CLIENT));
    UsageContext usage = ConnectionInfo.usage(attributes);
    if (verified.guest()) {
      // 이 연결이 구독하기 전에 이름을 남긴다 — 시청자 목록·채팅 방송이 명부에서 이름을 읽는다.
      ConnectionInfo info = ConnectionInfo.from(attributes);
      guestArrivals.connected(verified.guestName(), info.clientIp(), info.userAgent());
    }
    registry.register(sessionId, userId, clock.instant(), chatOnly, verified.guest(), usage);
    sockets.markConnected(sessionId);
    metrics.connect("ok");
    usageEvents.connected(usage);
    for (String victim : registry.evictBeyond(userId, properties.maxConnectionsPerUser())) {
      closer.close(
          victim,
          new CloseStatus(
              CloseStatus.POLICY_VIOLATION.getCode(), SessionCloser.TOO_MANY_CONNECTIONS),
          SessionCloser.TOO_MANY_CONNECTIONS);
    }
    return message;
  }

  /**
   * 티어표 세션 접속 — {@code Authorization}을 보지 않는다. 방문자 번호(8-4-4-4-12)가 없으면 {@code visitor-id-required},
   * 하트비트가 1~10000ms 밖이면 {@code heartbeat-required}, 같은 IP의 티어표 세션이 상한이면 {@code
   * too-many-connections}다. 표시 이름 {@code x-display-name}은 제어 문자를 빼고 앞뒤 공백을 지워 20자로 자른다.
   *
   * <p>Principal 이름은 연결마다 새로 만든 {@code tier-} + 무작위 값이다. 방 세션 표·이용 사건·사용자별 연결 상한에는 들어가지 않는다.
   */
  private Message<?> connectTier(Message<?> message, StompHeaderAccessor frame, String sessionId) {
    Optional<UUID> visitorId = VisitorIds.parse(frame.getFirstNativeHeader(VisitorIds.HEADER));
    if (visitorId.isEmpty()) {
      return reject(sessionId, CommonErrorCode.VISITOR_ID_REQUIRED);
    }
    long clientSends = frame.getHeartbeat()[0];
    if (clientSends < 1 || clientSends > MAX_CLIENT_HEARTBEAT) {
      return reject(sessionId, RealtimeErrorCode.HEARTBEAT_REQUIRED);
    }
    TierSessions.TierSession session =
        new TierSessions.TierSession(
            sessionId,
            visitorId.get(),
            displayName(frame.getFirstNativeHeader(DISPLAY_NAME)),
            ConnectionInfo.from(frame.getSessionAttributes()).clientIp(),
            HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextInt()));
    if (!tierSessions.register(session)) {
      return reject(sessionId, RealtimeErrorCode.TOO_MANY_CONNECTIONS);
    }
    frame.setUser(
        new UserPrincipal(TIER_PRINCIPAL_PREFIX + UUID.randomUUID().toString().replace("-", "")));
    sockets.markConnected(sessionId);
    metrics.connect("ok");
    return message;
  }

  /**
   * @return 제어 문자를 빼고 앞뒤 공백을 지워 20자(코드 포인트)로 자른 값 — 없거나 비면 null
   */
  static String displayName(String raw) {
    if (raw == null) {
      return null;
    }
    StringBuilder cleaned = new StringBuilder();
    raw.codePoints().filter(c -> !Character.isISOControl(c)).forEach(cleaned::appendCodePoint);
    String name = cleaned.toString().strip();
    if (name.codePointCount(0, name.length()) > DISPLAY_NAME_MAX) {
      name = name.substring(0, name.offsetByCodePoints(0, DISPLAY_NAME_MAX)).strip();
    }
    return name.isEmpty() ? null : name;
  }

  /** 검증한 토큰 — 헤더가 없거나 접두가 없거나 검증에 실패하면 null. */
  private VerifiedAccessToken authenticate(String authorization) {
    if (authorization == null || !authorization.startsWith(BEARER)) {
      return null;
    }
    return tokens.verify(authorization.substring(BEARER.length())).orElse(null);
  }

  /**
   * 거부 ERROR를 보내고 CONNECT를 버린다 — 브로커가 CONNECT를 받지 않으니 CONNECTED도 가지 않는다. 소켓은 닫는 중으로 표시해, 스프링이 ERROR
   * 뒤 소켓을 닫는 동안 이어 온 프레임을 통지·로그 없이 버린다.
   *
   * <p>예외로 거부하지 않는다. 수신 순서 보존 데코레이터가 인터셉터 예외를 삼키고 ERROR 로그만 남겨, 스프링 오류 처리기까지 닿지 않는다.
   */
  private Message<?> reject(String sessionId, ErrorCode errorCode) {
    metrics.connect(errorCode.slug());
    sockets.markClosing(sessionId, null);
    notices.connectRejected(sessionId, errorCode);
    return null;
  }

  /** 네이티브 헤더 이름은 대소문자를 가린다 — 정확한 철자만 읽는다. */
  private static void putUsage(StompHeaderAccessor frame, Map<String, Object> attributes) {
    if (NoTrack.signals(frame.getFirstNativeHeader(NoTrack.HEADER))) {
      attributes.put(ConnectionInfo.OPTED_OUT, true);
    }
    if (Boolean.TRUE.equals(attributes.get(ConnectionInfo.OPTED_OUT))) {
      attributes.remove(ConnectionInfo.VISITOR_ID);
      return;
    }
    VisitorIds.parse(frame.getFirstNativeHeader(VisitorIds.HEADER))
        .ifPresent(visitorId -> attributes.put(ConnectionInfo.VISITOR_ID, visitorId));
  }

  static boolean isValidClient(String value) {
    if (value == null || value.isEmpty() || value.length() > X_CLIENT_MAX) {
      return false;
    }
    return value.chars().allMatch(c -> c >= 0x20 && c <= 0x7E);
  }

  /**
   * 연결의 사용자.
   *
   * @param name userId
   */
  record UserPrincipal(String name) implements Principal {

    @Override
    public String getName() {
      return name;
    }
  }
}
