package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.usage.UsageContext;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 로컬 세션 표를 WebSocket 없이 채우고 비운다 — 접속 상태 테스트가 「로컬 표에 있는 쌍」을 만들 때 쓴다. 표의 쓰기 메서드가 패키지 전용이라 같은 패키지에 둔다.
 */
public final class LocalTables {

  private LocalTables() {}

  /** 연결이 없으면 확장 연결로 등록하고 그 방 짝을 더한다. */
  public static void subscribe(
      LocalSessionRegistry registry, String connectionId, UUID userId, String roomId) {
    subscribe(registry, connectionId, userId, roomId, false, UsageContext.NONE);
  }

  /**
   * 연결이 없으면 주어진 종류로 등록하고 그 방 짝을 더한다.
   *
   * @param chatOnly 채팅 전용 연결(웹)인지
   * @param usage CONNECT 때 정한 기록 문맥 — 비회원 연결이면 {@code guest}가 참이다
   */
  public static void subscribe(
      LocalSessionRegistry registry,
      String connectionId,
      UUID userId,
      String roomId,
      boolean chatOnly,
      UsageContext usage) {
    Connection connection =
        registry
            .connection(connectionId)
            .orElseGet(
                () ->
                    registry.register(
                        connectionId, userId, Instant.now(), chatOnly, usage.guest(), usage));
    registry.addSubscription(connection, roomId, "sub-" + roomId, Destinations.roomTopic(roomId));
  }

  /** 그 방 짝만 뺀다. */
  public static void release(LocalSessionRegistry registry, String connectionId, String roomId) {
    registry
        .connection(connectionId)
        .ifPresent(connection -> registry.removePair(connection, roomId));
  }

  /** 연결을 뺀다. */
  public static void disconnect(LocalSessionRegistry registry, String connectionId) {
    registry.connection(connectionId).ifPresent(registry::unregister);
  }

  /** 표를 비운다. */
  public static void clear(LocalSessionRegistry registry) {
    for (Connection connection : List.copyOf(registry.connections())) {
      registry.unregister(connection);
    }
  }
}
