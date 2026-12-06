package com.yris.cowatch.common.event.rabbit;

import com.yris.cowatch.common.realtime.BindStatus;
import com.yris.cowatch.common.realtime.RoomBinding;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 방 바인딩 — 이 서버에 접속자가 있는 방의 메시지만 브로커에서 받도록, 방마다 참조 수를 세어 처음 생길 때 묶고 마지막이 사라질 때 푼다.
 *
 * <p>호출 단위는 (연결, 방) 쌍이다. 묶기는 브로커 확인까지 기다리되 1초를 넘기지 않고, 어떤 경우에도 예외를 던지지 않는다. 브로커가 끊겼거나 확인이 제때 오지 않으면
 * 참조 수만 올려 두고 미확인으로 돌려준다 — 구독은 그대로 받아들여야 브로커 정비 중에 다시 붙은 사용자가 접속에서 빠지지 않는다. 미확인 방은 1초마다 다시 묶고, 그 사이
 * 놓친 강퇴·종료는 묶은 직후의 감사가 거둔다.
 *
 * <p>동시성 규칙은 둘이다.
 *
 * <ul>
 *   <li>참조 수와 확인 여부는 방 원소 하나의 원자 갱신으로만 바꾼다
 *   <li>브로커 호출(묶기·풀기)은 방 잠금 안에서만 한다. 방마다 잠금이 따로라 다른 방끼리는 서로 기다리지 않는다
 * </ul>
 *
 * <p>풀기 전에는 「참조가 0이면 미확인」 표시를 같은 원자 갱신으로 먼저 한다. 그 사이 참조를 올린 묶기가 곧 풀릴 바인딩을 확인된 것으로 읽으면, 그 방은 접속자가
 * 있는데 메시지를 받지 못한다.
 *
 * <p>확인은 「몇 번째 연결에서 확인했나」로 적는다. 이 서버의 큐는 연결에 묶여 있어, 연결이 바뀌면 바인딩이 전부 사라진다 — 연결 세대가 바뀐 방은 저절로 미확인이
 * 된다.
 */
@Slf4j
@Component
@Profile("!stub")
public class RabbitRoomBinding implements RoomBinding {

  /** 묶기 한 번의 마감 — 방 잠금 대기까지 넣은 값이다. */
  static final Duration ACQUIRE_DEADLINE = Duration.ofSeconds(1);

  /** 브로커 호출을 기다리는 상한 — 남은 시간이 이보다 짧으면 묶기를 시작하지 않는다. */
  static final Duration BIND_BUDGET = RoomBindingChannel.CALL_TIMEOUT;

  /** 풀기의 방 잠금 대기 마감. */
  static final Duration RELEASE_DEADLINE = Duration.ofSeconds(1);

  /** 다시 묶기의 방 잠금 대기 — 유지 스레드가 한 방에 오래 묶이지 않게 한다. */
  static final Duration REBIND_LOCK_WAIT = Duration.ofSeconds(1);

  private static final long NEVER = -1;

  /**
   * 방 하나의 상태.
   *
   * @param references 이 방을 구독한 (연결, 방) 쌍의 수
   * @param confirmedGeneration 바인딩을 확인한 연결 세대, 확인한 적 없으면 {@link #NEVER}
   * @param unbindPending 참조가 0인데 방 잠금을 못 잡아 아직 풀지 못했다
   * @param lock 브로커 호출을 줄 세우는 방 잠금
   */
  private record Room(
      int references, long confirmedGeneration, boolean unbindPending, ReentrantLock lock) {

    static Room first() {
      return new Room(1, NEVER, false, new ReentrantLock());
    }

    Room referenced() {
      return new Room(references + 1, confirmedGeneration, false, lock);
    }

    Room released() {
      return new Room(references - 1, confirmedGeneration, unbindPending, lock);
    }

    Room confirmedAt(long generation) {
      return new Room(references, generation, unbindPending, lock);
    }

    Room unconfirmed() {
      return new Room(references, NEVER, unbindPending, lock);
    }

    Room awaitingUnbind() {
      return new Room(references, confirmedGeneration, true, lock);
    }
  }

  private final ConcurrentHashMap<String, Room> rooms = new ConcurrentHashMap<>();
  private final BridgeConnectionState state;
  private final RoomBindingChannel channel;

  /** 큐가 없다는 거부를 받았다 — 다시 묶기 전에 자원을 다시 선언한다. */
  private volatile boolean redeclareBeforeRetry;

  public RabbitRoomBinding(
      BridgeConnectionState state, RoomBindingChannel channel, BridgeMetrics metrics) {
    this.state = state;
    this.channel = channel;
    metrics.bindings(this, RabbitRoomBinding::confirmedCount);
  }

  @Override
  public BindStatus acquire(String roomId) {
    long deadline = System.nanoTime() + ACQUIRE_DEADLINE.toNanos();
    Room room =
        rooms.compute(
            roomId, (id, current) -> current == null ? Room.first() : current.referenced());
    if (confirmedNow(room)) {
      return BindStatus.CONFIRMED;
    }
    if (state.stopping() || !state.consumeConnected()) {
      return BindStatus.UNCONFIRMED;
    }
    if (!lock(room.lock(), deadline - System.nanoTime())) {
      return BindStatus.UNCONFIRMED;
    }
    try {
      Room latest = rooms.get(roomId);
      if (latest == null) {
        return BindStatus.UNCONFIRMED;
      }
      if (confirmedNow(latest)) {
        return BindStatus.CONFIRMED;
      }
      if (deadline - System.nanoTime() < BIND_BUDGET.toNanos()) {
        return BindStatus.UNCONFIRMED;
      }
      return bindLocked(roomId) ? BindStatus.CONFIRMED : BindStatus.UNCONFIRMED;
    } finally {
      room.lock().unlock();
    }
  }

  @Override
  public void release(String roomId) {
    AtomicBoolean unpaired = new AtomicBoolean();
    Room room =
        rooms.compute(
            roomId,
            (id, current) -> {
              if (current == null || current.references() == 0) {
                unpaired.set(true);
                return current;
              }
              return current.released();
            });
    if (unpaired.get()) {
      log.atWarn().setMessage("bridge.bind.unpaired-release").addKeyValue("roomId", roomId).log();
      return;
    }
    if (room.references() > 0) {
      return;
    }
    if (state.stopping() || !state.consumeConnected()) {
      // 이 서버의 큐는 연결과 함께 사라진다 — 풀 것이 없다.
      rooms.computeIfPresent(roomId, (id, current) -> current.references() == 0 ? null : current);
      return;
    }
    unbindIfUnused(roomId, room.lock(), RELEASE_DEADLINE);
  }

  /**
   * 참조가 있는 방을 전부 다시 묶는다 — 새 연결이 생겼거나 소비자가 다시 시작한 뒤다. 확인 여부와 무관하게 다시 묶는다(큐가 새로 선언됐을 수 있다). 참조가 0인데
   * 풀지 못하고 남은 방은 푼다.
   *
   * @return 확인된 방 수
   */
  int rebindAll() {
    int confirmed = 0;
    for (String roomId : List.copyOf(rooms.keySet())) {
      Room room = rooms.get(roomId);
      if (room == null) {
        continue;
      }
      if (room.references() == 0) {
        unbindIfUnused(roomId, room.lock(), REBIND_LOCK_WAIT);
      } else if (bindWithLock(roomId, room.lock())) {
        confirmed++;
      }
    }
    return confirmed;
  }

  /**
   * 미확인 방을 다시 묶고, 풀기 대기 방을 푼다. 소비 연결이 끊겼거나 종료 중이면 아무것도 하지 않는다.
   *
   * @return 이번에 확인된 방 수
   */
  int retryUnconfirmed() {
    if (state.stopping() || !state.consumeConnected()) {
      return 0;
    }
    List<String> unconfirmed = new ArrayList<>();
    List<String> awaitingUnbind = new ArrayList<>();
    rooms.forEach(
        (roomId, room) -> {
          if (room.references() > 0 && !confirmedNow(room)) {
            unconfirmed.add(roomId);
          } else if (room.references() == 0 && room.unbindPending()) {
            awaitingUnbind.add(roomId);
          }
        });
    if (unconfirmed.isEmpty() && awaitingUnbind.isEmpty()) {
      return 0;
    }
    if (redeclareBeforeRetry) {
      redeclareBeforeRetry = false;
      try {
        channel.redeclare();
      } catch (RuntimeException e) {
        redeclareBeforeRetry = true;
        logFailed("*", "redeclare", e);
        return 0;
      }
    }
    int confirmed = 0;
    for (String roomId : unconfirmed) {
      Room room = rooms.get(roomId);
      if (room != null && bindWithLock(roomId, room.lock())) {
        confirmed++;
      }
    }
    for (String roomId : awaitingUnbind) {
      Room room = rooms.get(roomId);
      if (room != null) {
        unbindIfUnused(roomId, room.lock(), REBIND_LOCK_WAIT);
      }
    }
    return confirmed;
  }

  private long confirmedCount() {
    return rooms.values().stream().filter(this::confirmedNow).count();
  }

  /**
   * @return 그 방의 참조 수 — 모르는 방이면 0
   */
  public int references(String roomId) {
    Room room = rooms.get(roomId);
    return room == null ? 0 : room.references();
  }

  /**
   * @return 그 방의 상태를 들고 있는지
   */
  public boolean tracked(String roomId) {
    return rooms.containsKey(roomId);
  }

  /**
   * @return 그 방의 바인딩을 지금 연결에서 확인했는지
   */
  public boolean confirmed(String roomId) {
    Room room = rooms.get(roomId);
    return room != null && confirmedNow(room);
  }

  private boolean confirmedNow(Room room) {
    return room.confirmedGeneration() != NEVER
        && state.consumeConnected()
        && room.confirmedGeneration() == state.generation();
  }

  private boolean bindWithLock(String roomId, ReentrantLock lock) {
    if (!lock(lock, REBIND_LOCK_WAIT.toNanos())) {
      return false;
    }
    try {
      Room latest = rooms.get(roomId);
      if (latest == null || latest.references() == 0) {
        return false;
      }
      return bindLocked(roomId);
    } finally {
      lock.unlock();
    }
  }

  /** 방 잠금을 쥔 채 부른다. */
  private boolean bindLocked(String roomId) {
    long generation = state.generation();
    if (!state.consumeConnected()) {
      return false;
    }
    try {
      channel.bind(roomId);
    } catch (RuntimeException e) {
      if (RoomBindingChannel.isNotFound(e)) {
        redeclareBeforeRetry = true;
      }
      logFailed(roomId, "bind", e);
      return false;
    }
    Room updated = rooms.computeIfPresent(roomId, (id, room) -> room.confirmedAt(generation));
    return updated != null && confirmedNow(updated);
  }

  private void unbindIfUnused(String roomId, ReentrantLock lock, Duration wait) {
    if (!lock(lock, wait.toNanos())) {
      rooms.computeIfPresent(
          roomId, (id, room) -> room.references() == 0 ? room.awaitingUnbind() : room);
      return;
    }
    try {
      AtomicBoolean unused = new AtomicBoolean();
      rooms.computeIfPresent(
          roomId,
          (id, room) -> {
            if (room.references() > 0) {
              return room;
            }
            unused.set(true);
            return room.unconfirmed();
          });
      if (!unused.get()) {
        return;
      }
      if (state.consumeConnected() && !state.stopping()) {
        try {
          channel.unbind(roomId);
        } catch (RuntimeException e) {
          // 남은 바인딩은 구독자 없는 방의 메시지를 받을 뿐이고, 다음 묶기가 그대로 다시 쓴다.
          logFailed(roomId, "unbind", e);
        }
      }
      rooms.computeIfPresent(roomId, (id, room) -> room.references() == 0 ? null : room);
    } finally {
      lock.unlock();
    }
  }

  private static boolean lock(ReentrantLock lock, long waitNanos) {
    try {
      return waitNanos > 0 && lock.tryLock(waitNanos, TimeUnit.NANOSECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private static void logFailed(String roomId, String op, RuntimeException failure) {
    Throwable root = failure;
    while (root.getCause() != null && root.getCause() != root) {
      root = root.getCause();
    }
    log.atWarn()
        .setMessage("bridge.bind.failed")
        .addKeyValue("roomId", roomId)
        .addKeyValue("op", op)
        .addKeyValue("result", root.getClass().getSimpleName())
        .log();
  }
}
