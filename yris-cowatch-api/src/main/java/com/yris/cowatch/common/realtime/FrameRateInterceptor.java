package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.web.StompErrors;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.Ordered;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

/**
 * 수신 속도(RATE_LIMIT) — 연결마다 토큰 버킷으로 수신 프레임을 센다. 목적지 판정이 버리는 프레임도 세도록 그 앞에 둔다.
 *
 * <p>CONNECT·DISCONNECT(합성 포함)·재투입 프레임은 세지도 버리지도 않는다 — 합성 DISCONNECT를 버리면 단순 브로커가 그 세션 구독을 지우지 못한다.
 * 하트비트는 센다: 협상된 클라이언트 송신 간격은 서버 수신 설정(10초)보다 짧아질 수 없어 정상 클라이언트는 한도에 닿지 않고, 세지 않으면 쉼 없이 보낸 하트비트가 공용
 * 수신 실행기에 쌓여 같은 서버의 다른 연결까지 늦춘다. 수신 실행기에 넣기 전(보내는 쪽 스레드의 {@code preSend})에 판정해 쌓이지 않는다.
 *
 * <p>버킷이 비면 버리고 {@code frame-rate-exceeded}를 연결당 초당 1회까지 통지한다(버린 프레임의 {@code x-request-id}·목적지). 버린
 * 하트비트는 통지하지 않는다. 넘침 구간이 한도를 넘거나 1초 고정 창의 도착(버림 포함)이 극단 값을 넘으면 1008로 닫는다. 서버가 닫기로 한 연결의 프레임은 통지 없이
 * 버린다.
 *
 * <p>버킷은 소켓 표의 소켓에 붙어 소켓과 함께 사라진다. 소켓 표에 없는 세션(닫힘 정리 뒤 순서 줄에 남은 프레임)의 프레임은 버킷을 새로 만들지 않고 버린다 — 만들면
 * 지울 계기가 없어 연결이 바뀔 때마다 쌓인다.
 */
@Component
public class FrameRateInterceptor implements ChannelInterceptor, Ordered {

  private final SocketTable sockets;
  private final SessionCloser closer;
  private final StompErrors errors;
  private final RealtimeMetrics metrics;
  private final RealtimeProperties properties;
  private final LongSupplier nanoTime;

  @Autowired
  public FrameRateInterceptor(
      SocketTable sockets,
      SessionCloser closer,
      @Lazy StompErrors errors,
      RealtimeMetrics metrics,
      RealtimeProperties properties) {
    this(sockets, closer, errors, metrics, properties, System::nanoTime);
  }

  FrameRateInterceptor(
      SocketTable sockets,
      SessionCloser closer,
      StompErrors errors,
      RealtimeMetrics metrics,
      RealtimeProperties properties,
      LongSupplier nanoTime) {
    this.sockets = sockets;
    this.closer = closer;
    this.errors = errors;
    this.metrics = metrics;
    this.properties = properties;
    this.nanoTime = nanoTime;
  }

  @Override
  public int getOrder() {
    return InterceptorOrder.RATE_LIMIT;
  }

  @Override
  public Message<?> preSend(Message<?> message, MessageChannel channel) {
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
    if (sockets.isClosing(sessionId)) {
      metrics.dropped("closing");
      return null;
    }
    long now = nanoTime.getAsLong();
    Optional<FrameRate> state =
        sockets.frameRate(sessionId, () -> new FrameRate(properties.rate(), now));
    if (state.isEmpty()) {
      metrics.dropped("closing");
      return null;
    }
    FrameRate rate = state.get();
    FrameRate.Decision decision = rate.arrive(now);
    if (decision == FrameRate.Decision.PASS) {
      return message;
    }
    metrics.dropped("rate");
    if (decision == FrameRate.Decision.CLOSE) {
      closer.close(
          sessionId,
          new CloseStatus(
              CloseStatus.POLICY_VIOLATION.getCode(), RealtimeErrorCode.FRAME_RATE_EXCEEDED.slug()),
          RealtimeErrorCode.FRAME_RATE_EXCEEDED.slug());
    } else if (type != SimpMessageType.HEARTBEAT && rate.claimNotice(now)) {
      errors.sendToSession(
          sessionId,
          RealtimeErrorCode.FRAME_RATE_EXCEEDED,
          SimpMessageHeaderAccessor.getDestination(headers),
          StompHeaderAccessor.wrap(message).getFirstNativeHeader("x-request-id"));
    }
    return null;
  }
}
