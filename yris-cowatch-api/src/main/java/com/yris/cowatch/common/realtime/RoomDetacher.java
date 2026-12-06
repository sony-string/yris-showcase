package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Subscription;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 한 세션의 한 방 구독을 거두는 한 곳 — 강퇴 회수·종료 명령·감사가 부른다. 연결은 닫지 않는다.
 *
 * <p>순서가 고정이다: 로컬 표에서 짝을 빼며 그 방 구독 id들을 얻고 → 단순 브로커에서 그 id들을 해지하고 → 알림·해제 훅·{@code release}. 브로커를
 * 먼저 지우면 등록과 겹칠 때 브로커 구독만 남고, 로컬 표만 보는 감사가 찾지 못한다. 아직 등록되지 않은 구독은 등록 직전 확인이 막는다.
 */
@Component
public class RoomDetacher {

  /** 거둔 뒤 보낼 알림. */
  @FunctionalInterface
  interface Notice {

    /**
     * @param sessionId 거둔 세션
     * @param removed 거둔 구독(구독 id → 목적지·등록 확인)
     */
    void send(String sessionId, Map<String, Subscription> removed);
  }

  private final LocalSessionRegistry registry;
  private final SimpleBrokerSubscriptions broker;
  private final RoomSubscriptions subscriptions;
  private final RoomBinding binding;

  public RoomDetacher(
      LocalSessionRegistry registry,
      SimpleBrokerSubscriptions broker,
      RoomSubscriptions subscriptions,
      RoomBinding binding) {
    this.registry = registry;
    this.broker = broker;
    this.subscriptions = subscriptions;
    this.binding = binding;
  }

  /**
   * 거둔다. 거둘 짝이 이미 없으면 알림·훅 없이 끝낸다.
   *
   * @return 이번에 거뒀으면 true
   */
  boolean detach(Connection connection, String roomId, Notice notice) {
    connection.lock().lock();
    try {
      Map<String, Subscription> removed = registry.removePair(connection, roomId);
      if (removed == null) {
        return false;
      }
      String sessionId = connection.connectionId();
      removed.keySet().forEach(subscriptionId -> broker.unregister(sessionId, subscriptionId));
      notice.send(sessionId, removed);
      subscriptions.released(connection, roomId);
      binding.release(roomId);
      return true;
    } finally {
      connection.lock().unlock();
    }
  }
}
