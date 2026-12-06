package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.room.RoomErrorCode;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.Ordered;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.OrderedMessageChannelDecorator;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.UserDestinationMessageHandler;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/**
 * 목적지·방 구독·전송 판정(ACCESS).
 *
 * <ul>
 *   <li>SUBSCRIBE: 방 토픽은 {@link RoomSubscriptions} 순서로 처리하고, 개인 큐 둘은 큐마다 구독 하나로 통과시킨다. 이미 구독 중인
 *       목적지를 다른 구독 id로 다시 구독하거나 그 밖 목적지면 {@code invalid-destination}.
 *   <li>SEND: 방 전송 목적지만, 이 연결이 그 방을 구독 중일 때만(로컬 표 — Redis를 보지 않는다). 아니면 {@code not-a-member}. 그 밖
 *       목적지는 {@code invalid-destination} — {@code /topic}·{@code /queue}·{@code /user}로의 SEND는 단순
 *       브로커가 그대로 뿌리므로 반드시 막는다.
 *   <li>ACK·NACK·BEGIN·COMMIT·ABORT: 버리고 {@code invalid-destination}.
 *       UNSUBSCRIBE·DISCONNECT·CONNECT는 통과(정리는 여기서).
 * </ul>
 *
 * <p>위반은 예외가 아니라 프레임을 버리고(null) 그 세션에만 통지한다 — 인바운드 인터셉터가 예외를 내면 스프링이 연결을 닫는다.
 *
 * <p>티어표 세션({@link TierSessions#isTier})은 방 순서를 타지 않는다. SUBSCRIBE는 티어표 토픽·{@code
 * /user/queue/errors}만(구독 두 개까지, 넘으면 {@code connection-subscription-limit-reached}), SEND는 티어표 전송
 * 목적지만 통과시키고 나머지는 {@code invalid-destination}이다. 티어표 토픽 구독의 RECEIPT도 단순 브로커가 등록한 뒤에 보낸다.
 *
 * <p>단순 브로커의 구독 등록도 연결 잠금 안에서 한다: 등록 직전에 로컬 표에 그 구독 id가 같은 목적지로 없으면 등록하지 않고, 있으면 등록과 등록 뒤 확인을 마친 뒤
 * 잠금을 푼다. 그 사이 강퇴·종료로 거둬진 구독이 브로커에만 남지 않게 하고, RECEIPT를 등록 뒤에 보내 「이제부터 빠짐없이 받는다」를 지킨다.
 *
 * <p>같은 세션의 다음 프레임을 꺼내는 수신 순서 콜백은 이 인터셉터가 직접 실행한다. 스프링은 그 콜백을 처리 뒤 단계 인터셉터 목록의 맨 뒤에 두는데, 처리 뒤 단계는
 * 역순이라 콜백이 이 인터셉터의 등록 확인·RECEIPT 판단·잠금 해제보다 먼저 돌고(다음 프레임이 잠금 안·RECEIPT 판단 전에 끼어든다), 처리 전 단계에서 null을
 * 돌려주면 뒤 인터셉터의 처리 뒤 단계를 아예 부르지 않아 그 세션 수신 줄이 영원히 멈춘다. 그래서 처리 전 단계에서 콜백을 스프링 헤더에서 떼어 자기 헤더로 옮기고, 처리
 * 뒤 단계 맨 끝과 null로 막는 자리에서 실행한다.
 */
@Component
public class RoomAccessInterceptor implements ExecutorChannelInterceptor, Ordered {

  private final LocalSessionRegistry registry;
  private final RoomSubscriptions subscriptions;
  private final RoomNotices notices;
  private final SimpleBrokerSubscriptions broker;
  private final RealtimeMetrics metrics;
  private final TierSessions tierSessions;

  /** 옮겨 담은 수신 순서 콜백의 헤더 이름. */
  static final String NEXT_FRAME_TASK = "yrisNextFrameTask";

  /** 단순 브로커 등록을 잡고 있는 스레드의 연결 잠금 — 등록 뒤 단계에서 푼다. */
  private final ThreadLocal<ReentrantLock> registering = new ThreadLocal<>();

  public RoomAccessInterceptor(
      LocalSessionRegistry registry,
      @Lazy RoomSubscriptions subscriptions,
      @Lazy RoomNotices notices,
      SimpleBrokerSubscriptions broker,
      RealtimeMetrics metrics,
      TierSessions tierSessions) {
    this.registry = registry;
    this.subscriptions = subscriptions;
    this.notices = notices;
    this.broker = broker;
    this.metrics = metrics;
    this.tierSessions = tierSessions;
  }

  @Override
  public int getOrder() {
    return InterceptorOrder.ACCESS;
  }

  @Override
  public Message<?> preSend(Message<?> message, MessageChannel channel) {
    MessageHeaders headers = message.getHeaders();
    SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(headers);
    if (type == null) {
      return message;
    }
    if ((type == SimpMessageType.SUBSCRIBE || type == SimpMessageType.UNSUBSCRIBE)
        && SimpMessageHeaderAccessor.getSubscriptionId(headers) == null) {
      return withoutSubscriptionId();
    }
    String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
    String destination = SimpMessageHeaderAccessor.getDestination(headers);
    if (TierSessions.isTier(SimpMessageHeaderAccessor.getSessionAttributes(headers))) {
      return tier(message, type, sessionId, destination);
    }
    return switch (type) {
      case SUBSCRIBE -> subscribe(message, headers, sessionId, destination);
      case MESSAGE -> send(message, sessionId, destination);
      case UNSUBSCRIBE -> {
        subscriptions.unsubscribe(sessionId, SimpMessageHeaderAccessor.getSubscriptionId(headers));
        yield message;
      }
      case DISCONNECT -> {
        subscriptions.disconnect(sessionId);
        yield message;
      }
      case OTHER -> isStompFrame(message) ? reject(sessionId, destination, null) : message;
      default -> message;
    };
  }

  /** 티어표 세션의 프레임 — 방 표·방 훅을 부르지 않는다. */
  private Message<?> tier(
      Message<?> message, SimpMessageType type, String sessionId, String destination) {
    String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(message.getHeaders());
    return switch (type) {
      case SUBSCRIBE -> tierSubscribe(message, sessionId, subscriptionId, destination);
      case MESSAGE ->
          Destinations.sentTierBoard(destination).isPresent()
              ? message
              : reject(
                  sessionId,
                  destination,
                  StompHeaderAccessor.wrap(message).getFirstNativeHeader("x-request-id"));
      case UNSUBSCRIBE -> {
        tierSessions.unsubscribe(sessionId, subscriptionId);
        yield message;
      }
      case DISCONNECT -> {
        tierSessions.disconnect(sessionId);
        yield message;
      }
      case OTHER -> isStompFrame(message) ? reject(sessionId, destination, null) : message;
      default -> message;
    };
  }

  private Message<?> tierSubscribe(
      Message<?> message, String sessionId, String subscriptionId, String destination) {
    String boardId = Destinations.subscribedTierBoard(destination).orElse(null);
    if (boardId == null && !Destinations.USER_ERRORS.equals(destination)) {
      return reject(sessionId, destination, null);
    }
    return switch (tierSessions.subscribe(sessionId, subscriptionId, destination, boardId)) {
      case OK -> message;
      case DUPLICATE -> reject(sessionId, destination, null);
      case LIMIT -> {
        metrics.dropped("subscription-limit");
        notices.error(
            sessionId, RealtimeErrorCode.CONNECTION_SUBSCRIPTION_LIMIT_REACHED, destination, null);
        yield null;
      }
      case UNKNOWN -> null;
    };
  }

  private Message<?> subscribe(
      Message<?> message, MessageHeaders headers, String sessionId, String destination) {
    if (Destinations.isUserQueue(destination)) {
      return subscriptions.subscribeUserQueue(
          message, sessionId, SimpMessageHeaderAccessor.getSubscriptionId(headers), destination);
    }
    Optional<String> roomId = Destinations.subscribedRoom(destination);
    if (roomId.isEmpty()) {
      return reject(sessionId, destination, null);
    }
    return subscriptions.subscribe(
        message,
        sessionId,
        SimpMessageHeaderAccessor.getSubscriptionId(headers),
        destination,
        roomId.get(),
        (String) headers.get(SubscribeRetries.TOKEN));
  }

  private Message<?> send(Message<?> message, String sessionId, String destination) {
    String requestId = StompHeaderAccessor.wrap(message).getFirstNativeHeader("x-request-id");
    Optional<String> roomId = Destinations.sentRoom(destination);
    if (roomId.isEmpty()) {
      return reject(sessionId, destination, requestId);
    }
    if (!registry.hasPair(sessionId, roomId.get())) {
      metrics.dropped("not-a-member");
      notices.error(sessionId, RoomErrorCode.NOT_A_MEMBER, destination, requestId);
      return null;
    }
    return message;
  }

  /**
   * 구독 id가 없는 SUBSCRIBE·UNSUBSCRIBE — 통지·로그 없이 버리고 센다. 단순 브로커까지 넘기면 프레임마다 헤더 전체가 든 ERROR 로그를 남긴다.
   */
  private Message<?> withoutSubscriptionId() {
    metrics.dropped("destination");
    return null;
  }

  private Message<?> reject(String sessionId, String destination, String requestId) {
    metrics.dropped("destination");
    notices.error(sessionId, RoomErrorCode.INVALID_DESTINATION, destination, requestId);
    return null;
  }

  /** ACK·NACK·BEGIN·COMMIT·ABORT는 메시지 타입이 OTHER인 STOMP 프레임이다(하트비트는 따로 온다). */
  private static boolean isStompFrame(Message<?> message) {
    return StompHeaderAccessor.wrap(message).getCommand() != null;
  }

  @Override
  public Message<?> beforeHandle(
      Message<?> message, MessageChannel channel, MessageHandler handler) {
    Runnable next = OrderedMessageChannelDecorator.getNextMessageTask(message);
    Message<?> own = next == null ? message : withNextTaskMoved(message, next);
    Message<?> result;
    try {
      result = admit(own, handler);
    } catch (RuntimeException | Error e) {
      runNext(next);
      throw e;
    }
    if (result == null) {
      runNext(next);
    }
    return result;
  }

  /** 단순 브로커로 가는 방 목적지 SUBSCRIBE만 연결 잠금을 잡고 로컬 표와 대조한다. 막으면 잠금을 풀고 null. */
  private Message<?> admit(Message<?> message, MessageHandler handler) {
    if (!(handler instanceof SimpleBrokerMessageHandler)) {
      return message;
    }
    MessageHeaders headers = message.getHeaders();
    String destination = SimpMessageHeaderAccessor.getDestination(headers);
    if (SimpMessageHeaderAccessor.getMessageType(headers) != SimpMessageType.SUBSCRIBE
        || Destinations.subscribedRoom(destination).isEmpty()) {
      return message;
    }
    Connection connection =
        registry.connection(SimpMessageHeaderAccessor.getSessionId(headers)).orElse(null);
    if (connection == null) {
      return null;
    }
    ReentrantLock lock = connection.lock();
    lock.lock();
    String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(headers);
    if (subscriptionId == null
        || !registry.hasSubscription(connection, subscriptionId, destination)) {
      lock.unlock();
      return null;
    }
    registering.set(lock);
    return message;
  }

  @Override
  public void afterMessageHandled(
      Message<?> message, MessageChannel channel, MessageHandler handler, Exception ex) {
    try {
      handled(message, handler, ex);
    } finally {
      runNext(nextTaskOf(message));
    }
  }

  private void handled(Message<?> message, MessageHandler handler, Exception ex) {
    MessageHeaders headers = message.getHeaders();
    if (SimpMessageHeaderAccessor.getMessageType(headers) != SimpMessageType.SUBSCRIBE) {
      return;
    }
    String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
    String destination = SimpMessageHeaderAccessor.getDestination(headers);
    String receipt = StompHeaderAccessor.wrap(message).getReceipt();
    if (handler instanceof UserDestinationMessageHandler) {
      if (ex == null && receipt != null && Destinations.isUserQueue(destination)) {
        notices.receipt(sessionId, receipt);
      }
      return;
    }
    if (handler instanceof SimpleBrokerMessageHandler
        && Destinations.subscribedTierBoard(destination).isPresent()) {
      tierHandled(
          sessionId,
          SimpMessageHeaderAccessor.getSubscriptionId(headers),
          destination,
          receipt,
          ex);
      return;
    }
    ReentrantLock lock = registering.get();
    if (!(handler instanceof SimpleBrokerMessageHandler) || lock == null) {
      return;
    }
    registering.remove();
    try {
      String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(headers);
      Connection connection = registry.connection(sessionId).orElse(null);
      if (ex == null
          && connection != null
          && registry.hasSubscription(connection, subscriptionId, destination)) {
        registry.markConfirmed(connection, subscriptionId);
        if (receipt != null) {
          notices.receipt(sessionId, receipt);
        }
      } else {
        broker.unregister(sessionId, subscriptionId);
      }
    } finally {
      lock.unlock();
    }
  }

  /**
   * 단순 브로커가 티어표 토픽 구독을 올렸다 — 표에 그대로 있으면 RECEIPT, 그 사이 끊김·해제로 빠졌으면 브로커에서도 지운다(구독 표에 남은 브로커 구독이 없게).
   */
  private void tierHandled(
      String sessionId, String subscriptionId, String destination, String receipt, Exception ex) {
    if (ex == null && tierSessions.hasSubscription(sessionId, subscriptionId, destination)) {
      if (receipt != null) {
        notices.receipt(sessionId, receipt);
      }
      return;
    }
    broker.unregister(sessionId, subscriptionId);
  }

  /** 수신 순서 콜백을 스프링 헤더에서 떼어 이 인터셉터의 헤더로 옮긴 사본. 원 메시지는 세 처리기 작업이 함께 보므로 고치지 않는다. */
  private static Message<?> withNextTaskMoved(Message<?> message, Runnable next) {
    StompHeaderAccessor accessor = StompHeaderAccessor.wrap(message);
    for (Map.Entry<String, Object> header : message.getHeaders().entrySet()) {
      if (header.getValue() == next) {
        accessor.removeHeader(header.getKey());
      }
    }
    accessor.setHeader(NEXT_FRAME_TASK, next);
    return MessageBuilder.createMessage(message.getPayload(), accessor.getMessageHeaders());
  }

  /**
   * 처리 뒤 단계가 받은 메시지의 콜백 — 이 인터셉터가 옮긴 사본이면 옮긴 콜백, 뒤 인터셉터가 처리 전 단계를 막아 원 메시지가 왔으면 스프링 헤더의 콜백(그 경우 스프링
   * 콜백 인터셉터는 불리지 않는다).
   */
  private static Runnable nextTaskOf(Message<?> message) {
    Object moved = message.getHeaders().get(NEXT_FRAME_TASK);
    if (moved instanceof Runnable task) {
      return task;
    }
    return OrderedMessageChannelDecorator.getNextMessageTask(message);
  }

  private static void runNext(Runnable next) {
    if (next != null) {
      next.run();
    }
  }
}
