package com.yris.cowatch.common.realtime;

import com.yris.cowatch.common.exception.CommonErrorCode;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.stereotype.Component;

/**
 * 방 목적지 구독·해제·연결 끊김 — 한 연결의 짝(연결, 방)을 바꾸는 일은 모두 그 연결의 잠금 안에서 한다.
 *
 * <p>SUBSCRIBE 순서: ① 이 연결에 그 방 짝이 있으면 구독 id만 더한다(Redis 없음) ② 짝이 상한이면 거절 ③ 참여 검사 ④ 로컬 표 등록 ⑤ 방 바인딩 ⑥
 * 세션 수명 훅 ⑦ 참여 재확인. RECEIPT는 여기서 보내지 않는다 — 단순 브로커가 등록한 뒤(인터셉터의 처리 뒤 단계)에 보낸다.
 *
 * <p>(연결, 방) 정리 권한: 로컬 표에서 짝을 뺀 쪽만 해제 훅·{@code release}를 부른다 — 되돌리기·UNSUBSCRIBE·거두기·끊김이 겹쳐도 한 번이다.
 */
@Slf4j
@Component
public class RoomSubscriptions {

  private final LocalSessionRegistry registry;
  private final RoomAccess rooms;
  private final RoomBinding binding;
  private final SessionLifecycleListener lifecycle;
  private final SubscribeRetries retries;
  private final RoomNotices notices;
  private final RealtimeMetrics metrics;
  private final RealtimeProperties properties;

  public RoomSubscriptions(
      LocalSessionRegistry registry,
      RoomAccess rooms,
      RoomBinding binding,
      SessionLifecycleListener lifecycle,
      SubscribeRetries retries,
      RoomNotices notices,
      RealtimeMetrics metrics,
      RealtimeProperties properties) {
    this.registry = registry;
    this.rooms = rooms;
    this.binding = binding;
    this.lifecycle = lifecycle;
    this.retries = retries;
    this.notices = notices;
    this.metrics = metrics;
    this.properties = properties;
  }

  /**
   * 방 목적지 SUBSCRIBE 하나를 처리한다.
   *
   * @param message 원 프레임(재투입이면 재투입 표시가 붙은 것)
   * @param retryToken 재투입 표시, 첫 시도면 null
   * @return 통과면 그 메시지, 버리면 null
   */
  Message<?> subscribe(
      Message<?> message,
      String sessionId,
      String subscriptionId,
      String destination,
      String roomId,
      String retryToken) {
    Connection connection = registry.connection(sessionId).orElse(null);
    if (connection == null || subscriptionId == null) {
      return null;
    }
    connection.lock().lock();
    try {
      if (connection.removed()) {
        return null;
      }
      int attempt = 0;
      if (retryToken != null) {
        SubscribeRetries.Wait wait = retries.consume(sessionId, subscriptionId, retryToken);
        if (wait == null) {
          return null;
        }
        attempt = wait.attempt + 1;
      } else {
        retries.cancel(sessionId, subscriptionId);
      }
      return process(connection, message, subscriptionId, destination, roomId, attempt);
    } finally {
      connection.lock().unlock();
    }
  }

  private Message<?> process(
      Connection connection,
      Message<?> message,
      String subscriptionId,
      String destination,
      String roomId,
      int attempt) {
    String sessionId = connection.connectionId();
    UUID userId = connection.userId();
    if (registry.subscriptionIdInUseElsewhere(connection, subscriptionId, destination)) {
      return duplicate(sessionId, destination);
    }
    if (registry.hasPair(sessionId, roomId)) {
      if (registry.subscribedElsewhere(connection, roomId, subscriptionId, destination)) {
        return duplicate(sessionId, destination);
      }
      registry.addSubscription(connection, roomId, subscriptionId, destination);
      metrics.subscribe("ok");
      return message;
    }
    if (registry.roomCount(sessionId) >= properties.maxRoomsPerConnection()) {
      metrics.dropped("room-limit");
      notices.error(sessionId, RealtimeErrorCode.CONNECTION_ROOM_LIMIT_REACHED, destination, null);
      return null;
    }
    boolean paired = false;
    boolean bound = false;
    try {
      rooms.requireMember(roomId, userId);
      registry.addSubscription(connection, roomId, subscriptionId, destination);
      paired = true;
      if (binding.acquire(roomId) == BindStatus.UNCONFIRMED) {
        metrics.bindingUnconfirmed();
      }
      bound = true;
      lifecycle.onRoomSubscribed(sessionId, userId, roomId);
      rooms.requireMember(roomId, userId);
      metrics.subscribe("ok");
      return message;
    } catch (RoomAccessException e) {
      rollback(connection, roomId, paired, bound);
      metrics.subscribe("rejected");
      if (paired && endedOrMissing(e.errorCode())) {
        notices.roomEndedWithoutReason(sessionId, roomId);
      } else {
        notices.error(sessionId, e.errorCode(), destination, null);
      }
      return null;
    } catch (SessionLifecycleStoppedException e) {
      rollback(connection, roomId, paired, bound);
      return null;
    } catch (RuntimeException e) {
      rollback(connection, roomId, paired, bound);
      if (TransientFailures.isTransient(e)) {
        retries.noteTransientFailure();
        if (retries.schedule(sessionId, subscriptionId, message, attempt)) {
          metrics.subscribe("retry");
        } else {
          metrics.subscribe("retry-overflow");
        }
        return null;
      }
      metrics.subscribe("error");
      log.error("room subscribe failed roomId={}", roomId, e);
      notices.error(sessionId, CommonErrorCode.INTERNAL_ERROR, destination, null);
      return null;
    }
  }

  /**
   * 개인 큐 SUBSCRIBE — 개인 큐마다 구독 하나만 둔다. 같은 id로 같은 큐를 다시 구독하면 그대로 통과(단순 브로커가 대체한다). 쓰고 있는 id로 다른 큐·방
   * 목적지를 구독하면 버린다.
   *
   * @return 통과면 그 메시지, 버리면 null
   */
  Message<?> subscribeUserQueue(
      Message<?> message, String sessionId, String subscriptionId, String destination) {
    Connection connection = registry.connection(sessionId).orElse(null);
    if (connection == null || subscriptionId == null) {
      return message;
    }
    connection.lock().lock();
    try {
      if (connection.removed()) {
        return null;
      }
      if (registry.subscriptionIdInUseElsewhere(connection, subscriptionId, destination)
          || !registry.addUserQueue(connection, destination, subscriptionId)) {
        return duplicate(sessionId, destination);
      }
      return message;
    } finally {
      connection.lock().unlock();
    }
  }

  /**
   * 같은 목적지를 다른 구독 id로 다시 구독했거나, 쓰고 있는 구독 id로 다른 목적지를 구독했다 — 버리고 알린다(연결 유지). 앞의 것을 두면 방송 한 건이 구독 수만큼
   * 복제되고 재시도 대기 상한의 전제(방마다 목적지 셋)도 깨진다. 뒤의 것을 두면 단순 브로커의 목적지 캐시에 해지되지 않는 항목이 남는다.
   */
  private Message<?> duplicate(String sessionId, String destination) {
    metrics.dropped("destination");
    notices.error(sessionId, RoomErrorCode.INVALID_DESTINATION, destination, null);
    return null;
  }

  private static boolean endedOrMissing(RoomErrorCode errorCode) {
    return errorCode == RoomErrorCode.ROOM_ENDED || errorCode == RoomErrorCode.ROOM_NOT_FOUND;
  }

  /**
   * 되돌린다 — 짝이 생겼으면 짝을 빼고 해제 훅, 바인딩을 잡았으면 {@code release}. 바인딩이 예외로 끝났으면 잡은 것이 없어 풀지 않는다(묶기·풀기 횟수를
   * 맞춘다).
   */
  private void rollback(Connection connection, String roomId, boolean paired, boolean bound) {
    if (!paired || registry.removePair(connection, roomId) == null) {
      return;
    }
    released(connection, roomId);
    if (bound) {
      binding.release(roomId);
    }
  }

  /**
   * 구독 id 하나를 푼다 — 대기를 취소하고, 그 방의 마지막 목적지면 해제 훅·{@code release}.
   *
   * @return 통과시킬지(늘 true — 단순 브로커도 그 구독을 지워야 한다)
   */
  boolean unsubscribe(String sessionId, String subscriptionId) {
    Connection connection = registry.connection(sessionId).orElse(null);
    if (connection == null || subscriptionId == null) {
      return true;
    }
    connection.lock().lock();
    try {
      retries.cancel(sessionId, subscriptionId);
      registry.removeUserQueue(connection, subscriptionId);
      LocalSessionRegistry.RemovedSubscription removed =
          registry.removeSubscription(connection, subscriptionId);
      if (removed != null && removed.pairRemoved()) {
        released(connection, removed.roomId());
        binding.release(removed.roomId());
      }
      return true;
    } finally {
      connection.lock().unlock();
    }
  }

  /**
   * 연결이 닫혔다 — 로컬 표에서 빼고 끊김 훅을 방 목록과 함께 한 번, {@code release}를 방마다. 두 번 불려도 한 번이다. 구독한 방이 없던 연결은 훅을
   * 부르지 않는다(접속 상태가 치울 짝이 없다).
   */
  void disconnect(String sessionId) {
    retries.cancelSession(sessionId);
    Connection connection = registry.connection(sessionId).orElse(null);
    if (connection == null) {
      return;
    }
    connection.lock().lock();
    try {
      Set<String> roomIds = registry.unregister(connection);
      if (roomIds == null || roomIds.isEmpty()) {
        return;
      }
      try {
        lifecycle.onDisconnected(sessionId, connection.userId(), roomIds, connection.usage());
      } catch (SessionLifecycleStoppedException e) {
        // 종료 중 — 접속 정리는 접속 상태가 스스로 한다.
      } catch (RuntimeException e) {
        metrics.hookFailed("disconnected");
        roomIds.forEach(roomId -> log.warn("session disconnect hook failed roomId={}", roomId));
      }
      roomIds.forEach(binding::release);
    } finally {
      connection.lock().unlock();
    }
  }

  /** 해제 훅 — 예외는 삼키고 지표·WARN(방 ID만)을 남긴다. 종료 중 거부는 지표·로그 없이 삼킨다. */
  void released(Connection connection, String roomId) {
    try {
      lifecycle.onRoomReleased(
          connection.connectionId(), connection.userId(), roomId, connection.usage());
    } catch (SessionLifecycleStoppedException e) {
      // 종료 중 — 접속 정리는 접속 상태가 스스로 한다.
    } catch (RuntimeException e) {
      metrics.hookFailed("released");
      log.warn("room release hook failed roomId={}", roomId);
    }
  }
}
