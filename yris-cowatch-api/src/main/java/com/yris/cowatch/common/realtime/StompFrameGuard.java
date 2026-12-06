package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.realtime.SocketTable.Socket;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.Ordered;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompDecoder;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;
import org.springframework.web.socket.messaging.StompSubProtocolHandler;
import org.springframework.web.socket.messaging.SubProtocolWebSocketHandler;

/**
 * 채널에 닿기 전 단계의 프레임 거르기 — CONNECT 전에 온 CONNECT·STOMP 아닌 프레임과 해석할 수 없는 프레임은 ERROR와 1002로 닫되 로그를 남기지
 * 않고 {@code frames.dropped{reason=preconnect|parse}}로만 센다.
 *
 * <p>스프링 STOMP 처리기는 두 경우를 프레임마다 ERROR 로그로 남긴다. 해석 실패는 스택 트레이스와 함께 한 줄, CONNECT 전 프레임은 「세션을 모른다」로 한
 * 줄씩이라 웹소켓 메시지 하나에 프레임 1,000개를 이어 붙이면 로그가 1,000줄이다. 수신 속도 제한보다 앞 단계라 제한에도 걸리지 않고, 토큰 없이도 할 수 있다.
 * 스프링 로거를 통째로 끄면 그 클래스의 다른 오류까지 사라지므로, 스프링이 쓰는 해석기를 이 해석기로 바꿔 두 경우를 스프링에 넘기기 전에 가른다.
 *
 * <ul>
 *   <li>해석기: 해석이 실패하거나, 소켓이 CONNECT 전인데 첫 프레임이 CONNECT·STOMP가 아니면 그 세션을 닫기로 하고 프레임을 내주지 않는다
 *   <li>데코레이터: 스프링 해석기가 버퍼 한도로 실패할 경우(끝나지 않은 프레임이 쌓여 메시지 크기 상한을 넘음)를 넘기기 전에 가른다. 한도 검사가 이 해석기를 부르기
 *       전에 일어나기 때문이다. 닫기로 한 소켓의 뒤따르는 메시지는 넘기지 않는다
 *   <li>닫는 중·닫힌 소켓: 소켓 표에 없거나 닫는 중이거나 컨테이너가 닫힘을 알린 소켓의 메시지는 통지·로그 없이 버리고 {@code
 *       frames.dropped{reason=closing}}으로 센다. 서버가 닫기를 시작한 뒤에도 컨테이너는 한동안 소켓을 열린 것으로 보고, 그 사이 스프링이 닫힘
 *       정리에서 해석기를 먼저 지워 늦게 온 메시지가 「해석기 없음」 ERROR 로그를 스택 트레이스와 함께 남긴다. 해석기를 부르기 전에 던지므로 해석기로는 막을 수
 *       없다
 * </ul>
 *
 * <p>닫힘 알림은 스프링 정리보다 먼저 받는다(이 데코레이터가 가장 바깥이다). 검사를 지난 메시지가 스프링의 해석기 조회에 닿기 전에 정리가 끼어드는 틈은, 스프링에 넘기는
 * 세션을 감싸 닫힘을 알린 뒤로는 {@code isOpen()}이 false가 되게 해 막는다 — 스프링은 닫힌 세션의 메시지를 trace 로그만 남기고 버린다. 해석기 조회를
 * 지난 뒤 세션 정보 조회 전에 정리가 끼어드는 틈은, 닫힘 표시가 넘기는 중인 메시지의 세션 정보 조회가 끝나기를 기다려 막는다. 그 조회 뒤 같은 메시지에 묶여 온 프레임은
 * 수신 채널의 첫 인터셉터(이 클래스)가 닫힘 표시를 보고 버린다.
 *
 * <p>ERROR는 아웃바운드 채널로 보낸다 — 연결 뒤에는 브로커 송신이 같은 소켓에 동시에 쓸 수 있어 원 세션에 직접 쓰지 않는다. 스프링이 ERROR를 쓴 뒤 1002로
 * 닫는다.
 */
@Component
public class StompFrameGuard implements SmartInitializingSingleton, ChannelInterceptor, Ordered {

  /** 지금 이 스레드가 처리 중인 소켓 — 스프링 해석기는 세션을 모르므로 데코레이터가 넘겨 준다. */
  private static final ThreadLocal<Socket> CURRENT = new ThreadLocal<>();

  private static final byte[] EMPTY = new byte[0];

  private final SocketTable sockets;
  private final RealtimeMetrics metrics;
  private final ObjectProvider<MessageChannel> outbound;
  private final ObjectProvider<WebSocketHandler> webSocketHandler;

  public StompFrameGuard(
      SocketTable sockets,
      RealtimeMetrics metrics,
      @Qualifier("clientOutboundChannel") ObjectProvider<MessageChannel> outbound,
      @Qualifier("subProtocolWebSocketHandler") ObjectProvider<WebSocketHandler> webSocketHandler) {
    this.sockets = sockets;
    this.metrics = metrics;
    this.outbound = outbound;
    this.webSocketHandler = webSocketHandler;
  }

  /** 스프링 STOMP 처리기가 이 해석기를 쓰게 한다 — 처리기는 소켓이 열릴 때 그때의 해석기로 버퍼를 만든다. */
  @Override
  public void afterSingletonsInstantiated() {
    WebSocketHandler handler = webSocketHandler.getIfAvailable();
    if (handler == null) {
      return;
    }
    if (!(WebSocketHandlerDecorator.unwrap(handler) instanceof SubProtocolWebSocketHandler sub)) {
      throw new IllegalStateException("STOMP 처리기를 찾지 못했습니다 — 프레임 거르기를 걸 수 없습니다");
    }
    List<StompSubProtocolHandler> stomp =
        sub.getProtocolHandlers().stream()
            .filter(StompSubProtocolHandler.class::isInstance)
            .map(StompSubProtocolHandler.class::cast)
            .toList();
    if (stomp.isEmpty()) {
      throw new IllegalStateException("STOMP 처리기를 찾지 못했습니다 — 프레임 거르기를 걸 수 없습니다");
    }
    stomp.forEach(h -> h.setDecoder(new GuardedDecoder()));
  }

  @Override
  public int getOrder() {
    return InterceptorOrder.CLOSED;
  }

  /**
   * 수신 채널의 첫 인터셉터 — 프레임마다 불린다.
   *
   * <p>읽기 스레드가 쥔 처리 중 잠금을 놓는다. 스프링은 세션 정보를 꺼낸 뒤에 프레임을 채널에 넘기므로 여기 닿았으면 닫힘 정리가 기다려야 할 틈은 지났다 — 닫힘
   * 정리는 같은 메시지에 묶여 온 뒤 프레임의 처리(느린 참여 확인 등)를 기다리지 않는다.
   *
   * <p>컨테이너가 닫힘을 알린 소켓의 프레임은 통지·로그 없이 버리고 {@code frames.dropped{reason=closing}}으로 센다 — 같은 메시지에 묶여
   * 온 뒤 프레임이 닫힌 뒤에 의존을 부르지 않게. CONNECT·DISCONNECT(스프링이 닫힘 정리에서 보내는 합성 DISCONNECT 포함)·재투입 프레임은 그대로
   * 넘긴다.
   */
  @Override
  public Message<?> preSend(Message<?> message, MessageChannel channel) {
    Socket current = CURRENT.get();
    if (current != null
        && current.session instanceof ClosingAwareSession view
        && view.handling.isHeldByCurrentThread()) {
      view.handling.unlock();
    }
    MessageHeaders headers = message.getHeaders();
    SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(headers);
    String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
    if (type == null
        || sessionId == null
        || type == SimpMessageType.CONNECT
        || type == SimpMessageType.DISCONNECT
        || headers.get(SubscribeRetries.TOKEN) != null) {
      return message;
    }
    boolean closed =
        sockets
            .socket(sessionId)
            .map(socket -> socket.session instanceof ClosingAwareSession view && view.closed)
            .orElse(false);
    if (closed) {
      metrics.dropped("closing");
      return null;
    }
    return message;
  }

  /**
   * 소켓 핸들러 데코레이터 — 버퍼 한도를 넘길 메시지와 닫기로 한 소켓·닫는 중·닫힌 소켓의 메시지를 넘기지 않고, 해석기에 지금 소켓을 알린다. 스프링에는 닫힘을 아는
   * 세션을 넘긴다.
   */
  WebSocketHandler decorate(WebSocketHandler handler) {
    return new WebSocketHandlerDecorator(handler) {
      @Override
      public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        super.afterConnectionEstablished(new ClosingAwareSession(session));
      }

      @Override
      public void handleMessage(WebSocketSession session, WebSocketMessage<?> message)
          throws Exception {
        Socket socket = sockets.socket(session.getId()).orElse(null);
        if (socket != null && socket.rejected) {
          return;
        }
        if (socket == null
            || socket.state == SocketTable.State.CLOSING
            || !(socket.session instanceof ClosingAwareSession view)) {
          metrics.dropped("closing");
          return;
        }
        view.handling.lock();
        try {
          if (view.closed) {
            metrics.dropped("closing");
            return;
          }
          int size = sizeOf(message);
          if (socket.pendingBytes + size > WebSocketConfig.MESSAGE_SIZE_LIMIT) {
            reject(socket, "parse");
            return;
          }
          socket.pendingBytes += size;
          CURRENT.set(socket);
          try {
            super.handleMessage(view, message);
          } finally {
            CURRENT.remove();
          }
        } finally {
          // 수신 채널의 첫 인터셉터가 이미 놓았을 수 있다.
          if (view.handling.isHeldByCurrentThread()) {
            view.handling.unlock();
          }
        }
      }

      @Override
      public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus)
          throws Exception {
        sockets
            .socket(session.getId())
            .map(socket -> socket.session)
            .filter(ClosingAwareSession.class::isInstance)
            .ifPresent(view -> ((ClosingAwareSession) view).markClosed());
        super.afterConnectionClosed(session, closeStatus);
      }
    };
  }

  /**
   * 스프링에 넘기는 세션 — 컨테이너가 닫힘을 알린 뒤로는 컨테이너가 아직 열린 것으로 보더라도 닫힌 세션으로 보인다.
   *
   * <p>닫힘 표시는 소켓 읽기 스레드가 스프링에 넘기는 중인 메시지가 세션 정보 조회를 마치기를(수신 채널의 첫 인터셉터에 닿거나 처리가 끝나기를) 기다린 뒤 돌아온다.
   * 스프링은 해석기를 꺼낸 뒤 해석하고 나서 세션 정보를 한 번 더 꺼내는데, 그 사이에 닫힘 정리가 둘을 차례로 지우면 해석기 조회는 지나고 세션 정보 조회에서 「세션을
   * 모른다」 ERROR 로그가 남는다. 수신 순서를 지키는 채널이라 수신 속도 한도의 1008 판정은 읽기 스레드가 아니라 수신 실행기에서 나고, 그동안 읽기 스레드는 닫는
   * 중 표시 전의 프레임을 계속 넘긴다. 닫힘 표시가 기다리게 해, 넘기는 중인 메시지는 정리 전에 세션 정보 조회를 마치고 뒤의 메시지와 같은 메시지의 뒤 프레임은 표시를
   * 보고 버린다.
   */
  static final class ClosingAwareSession extends WebSocketSessionDecorator {

    /** 넘기는 중인 메시지의 세션 정보 조회를 기다리는 상한 — 넘으면 기다리지 않고 정리한다(그때는 스프링 ERROR 로그 한 줄이 남을 수 있다). */
    private static final Duration HANDLING_WAIT = Duration.ofSeconds(2);

    /** 컨테이너가 닫힘을 알렸다 — 스프링 정리가 시작되기 전에 켠다. */
    volatile boolean closed;

    /** 읽기 스레드가 이 세션의 메시지를 스프링에 넘겨 세션 정보 조회가 끝날 때까지 쥔다. */
    final ReentrantLock handling = new ReentrantLock();

    ClosingAwareSession(WebSocketSession session) {
      super(session);
    }

    @Override
    public boolean isOpen() {
      return !closed && super.isOpen();
    }

    /** 닫힘을 표시하고, 스프링에 넘기는 중인 메시지가 있으면 끝나기를 기다린다. 같은 스레드가 넘기는 중에 닫았으면 기다리지 않는다. */
    void markClosed() {
      closed = true;
      try {
        if (handling.tryLock(HANDLING_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
          handling.unlock();
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  private static int sizeOf(WebSocketMessage<?> message) {
    if (message instanceof TextMessage text) {
      return text.asBytes().length;
    }
    if (message instanceof BinaryMessage binary) {
      return binary.getPayload().remaining();
    }
    return 0;
  }

  /** 그 소켓을 닫기로 한다 — 지표만 세고, ERROR를 보내 스프링이 1002로 닫게 한다. 로그는 남기지 않는다. */
  private void reject(Socket socket, String reason) {
    if (socket.rejected) {
      return;
    }
    socket.rejected = true;
    metrics.dropped(reason);
    String sessionId = socket.session.getId();
    sockets.markClosing(sessionId, null);
    StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
    error.setMessage("invalid-frame");
    error.setSessionId(sessionId);
    MessageChannel channel = outbound.getIfAvailable();
    if (channel != null) {
      channel.send(MessageBuilder.createMessage(EMPTY, error.getMessageHeaders()));
    }
  }

  /** 스프링 STOMP 처리기가 소켓마다 버퍼 앞에 쓰는 해석기. */
  private final class GuardedDecoder extends StompDecoder {

    @Override
    public List<Message<byte[]>> decode(
        ByteBuffer buffer, @Nullable MultiValueMap<String, String> partialMessageHeaders) {
      Socket socket = CURRENT.get();
      if (socket == null) {
        return super.decode(buffer, partialMessageHeaders);
      }
      List<Message<byte[]>> messages;
      try {
        messages = super.decode(buffer, partialMessageHeaders);
      } catch (RuntimeException e) {
        return refuse(socket, buffer, "parse");
      }
      socket.pendingBytes = buffer.remaining();
      Integer contentLength;
      try {
        contentLength =
            partialMessageHeaders == null
                ? null
                : StompHeaderAccessor.getContentLength(partialMessageHeaders);
      } catch (RuntimeException e) {
        // 끝나지 않은 프레임의 content-length가 숫자가 아니거나 int 범위를 넘는다. 버퍼를 비우지 않으면 스프링 버퍼가 같은 값을 다시 읽다
        // 같은 예외를 스택 트레이스와 함께 ERROR로 남긴다.
        return refuse(socket, buffer, "parse");
      }
      if (buffer.hasRemaining()
          && contentLength != null
          && contentLength > WebSocketConfig.MESSAGE_SIZE_LIMIT) {
        return refuse(socket, buffer, "parse");
      }
      if (socket.state == SocketTable.State.BEFORE_CONNECT
          && !messages.isEmpty()
          && !isConnect(messages.getFirst())) {
        return refuse(socket, buffer, "preconnect");
      }
      return messages;
    }

    /** 남은 바이트를 비워 스프링 버퍼에 다시 쌓이지 않게 하고 닫기로 한다. */
    private List<Message<byte[]>> refuse(Socket socket, ByteBuffer buffer, String reason) {
      buffer.position(buffer.limit());
      socket.pendingBytes = 0;
      reject(socket, reason);
      return List.of();
    }

    private static boolean isConnect(Message<byte[]> frame) {
      StompCommand command = StompHeaderAccessor.wrap(frame).getCommand();
      return command == StompCommand.CONNECT || command == StompCommand.STOMP;
    }
  }
}
