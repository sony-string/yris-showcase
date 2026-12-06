package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Subscription;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * 제어 명령 집행기 — 로컬 발행자와 서버 간 브리지의 제어 소비가 같은 집행기를 부른다. 이 서버의 연결만 다룬다.
 *
 * <ul>
 *   <li>회수: 그 사용자의 연결들에서 그 방 구독을 거두고 세션마다 {@code you-were-kicked}
 *   <li>종료: 채팅 전달이 그 방에 쌓아 둔 것을 먼저 내보내고(알림 뒤에 그 방 채팅이 나가지 않게), 받은 봉투를 그대로 방 알림 토픽에 보낸 뒤 그 방 구독을
 *       거둔다. 거둔 구독에 방송 전 브로커 등록 확인이 아닌 것이 있고 그 세션의 {@code room} 목적지 구독이 방송 전에 확인되지 않았으면 — 방 토픽 방송을
 *       못 받았다 — 그 세션 개인 큐에 같은 봉투를 보낸다
 * </ul>
 *
 * <p>방 토픽 방송은 동기 브로커 채널로 송신 대기열에 들어간 뒤에 구독을 지우므로, 거두기 전 구독자는 그 알림을 받는다.
 */
@Component
public class ControlCommandHandler {

  private final LocalSessionRegistry registry;
  private final RoomDetacher detacher;
  private final RoomNotices notices;
  private final ChatDelivery chatDelivery;
  private final RealtimeMetrics metrics;

  public ControlCommandHandler(
      LocalSessionRegistry registry,
      RoomDetacher detacher,
      RoomNotices notices,
      @Lazy ChatDelivery chatDelivery,
      RealtimeMetrics metrics) {
    this.registry = registry;
    this.detacher = detacher;
    this.notices = notices;
    this.chatDelivery = chatDelivery;
    this.metrics = metrics;
  }

  /** 그 사용자의 그 방 구독을 이 서버에서 거둔다. 거둘 것이 없으면 아무것도 하지 않는다. */
  public void revoke(String roomId, UUID userId) {
    for (Connection connection : registry.connectionsOf(userId)) {
      detacher.detach(
          connection, roomId, (sessionId, removed) -> notices.youWereKicked(sessionId, roomId));
    }
  }

  /**
   * 종료 봉투를 방송하고 그 방 구독을 이 서버에서 거둔다.
   *
   * <p>방송은 연결 잠금을 잡지 않으므로 거두는 시점의 「등록 확인됨」이 「방송 전에 브로커에 있었음」을 뜻하지 않는다 — 방송 뒤·거두기 전에 등록을 마친 구독은 방송을
   * 못 받았다. 그래서 방송 직전에 확인 순번을 잡아 두고, 그 뒤에 확인된 구독은 확인 전으로 친다.
   */
  public void end(String roomId, RoomEndedEnvelope envelope) {
    flushChat(roomId);
    long mark = registry.confirmationMark();
    notices.broadcastEnded(envelope);
    for (Connection connection : registry.connectionsInRoom(roomId)) {
      detacher.detach(
          connection,
          roomId,
          (sessionId, removed) -> {
            if (missedBroadcast(removed, mark)) {
              notices.roomEnded(sessionId, envelope);
            }
          });
    }
  }

  /** 채팅 전달이 그 방에 쌓아 둔 것을 종료 알림 전에 내보낸다. 실패해도 종료는 집행한다. */
  private void flushChat(String roomId) {
    try {
      chatDelivery.flushRoom(roomId);
    } catch (RuntimeException e) {
      metrics.chatDeliveryFailed();
    }
  }

  private static boolean missedBroadcast(Map<String, Subscription> removed, long mark) {
    boolean anyUnconfirmed = removed.values().stream().anyMatch(s -> !s.confirmedBefore(mark));
    boolean roomConfirmed =
        removed.values().stream()
            .anyMatch(s -> s.confirmedBefore(mark) && s.destination.endsWith("/room"));
    return anyUnconfirmed && !roomConfirmed;
  }
}
