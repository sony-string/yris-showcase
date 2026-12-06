package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.profile.GuestRoomNaming;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.realtime.SessionLifecycleListener;
import com.yris.cowatch.common.realtime.SessionLifecycleStoppedException;
import com.yris.cowatch.common.realtime.TransientFailures;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.AddResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.RemoveResult;
import com.yris.cowatch.presence.repository.WebAddResult;
import com.yris.cowatch.presence.repository.WebRemoveResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 세션 수명 훅 구현 — 실시간 연결이 (연결, 방) 쌍마다 한 번씩, 연결 잠금을 잡은 스레드에서 부른다. 부른 스레드에서 접속 상태 스크립트를 돌린다.
 *
 * <ul>
 *   <li>추가: 로컬 표의 연결 종류대로 — 확장 연결은 확장 연결 집계에, 채팅 전용 연결은 채팅 전용 집계에만 더한다. 표에 연결이 없으면(이미 닫힌 연결) 더하지
 *       않는다. 더한 뒤(이미 있었어도) 그 쌍이 로컬 표에 아직 있는지 다시 보고, 그새 빠졌으면 뺀다. 순간 장애는 재시도 목록에 넣고 예외를 그대로 던진다(연결이
 *       되돌리고 재시도한다). 그 밖 예외는 목록에 넣지 않고 던진다
 *   <li>제거: 두 집계에서 차례로 뺀다 — 끊김 훅은 로컬 표에서 연결을 뺀 뒤 불려 종류를 볼 수 없고, 그 연결이 없는 쪽 스크립트는 아무것도 바꾸지 않는다. 앞쪽이
 *       순간 장애가 아닌 예외로 끝나도 뒤쪽은 뺀다. 예외를 던지지 않는다. 순간 장애면 그 쌍과 남은 쌍을 더 부르지 않고 재시도 목록에 넣는다. 그 밖 예외는 그 쌍만
 *       ERROR로 남기고 다음 쌍을 잇는다
 *   <li>사용자의 첫·마지막 연결이면 그 방 발행을 요청한다 — 같은 사용자의 둘째 기기는 발행하지 않는다
 *   <li>비회원 연결이면 더한 뒤 그 방 이름의 보관 기한을 다시 건다(실패는 삼킨다) — 입장 없이 연결만 이어 가도 이름이 바뀌지 않게
 *   <li>제거 스크립트가 그 사용자의 그 방 마지막 연결(두 집계 합산)이 빠졌다며 첫 연결 시각을 돌려주면, 시스템 계정이 아닌 연결의 이용 사건 {@code
 *       room_leave}를 체류 초와 함께 남긴다(FDH-352). 끊긴 연결의 기록 문맥을 받은 해제(실시간 연결 기반의 훅)에서만 남기고, 문맥 없는 해제(재시도,
 *       재확인, 고아 정리)는 남기지 않는다
 * </ul>
 *
 * <p>재시도 목록이 상한에 닿으면 비우고 재동기화(자기 색인과 로컬 표의 차이만 맞춤)로 넘어간다 — 자기 쌍을 전부 지우고 다시 쓰면 그 사이 전원 나감이 발행되고 유예·빈
 * 방 원소가 잠깐 걸리기 때문이다.
 *
 * <p>종료 단계가 정지 표시를 켜면 이후 추가(훅·재시도·재구축·재동기화)는 {@link SessionLifecycleStoppedException}이다 — 데이터 접근
 * 예외가 아니라서 연결이 재시도하지 않는다. 추가·제거는 로그를 남기지 않는다.
 */
@Slf4j
@Service
public class PresenceService implements SessionLifecycleListener {

  private final PresenceRedisRepository repository;
  private final LocalSessionRegistry registry;
  private final ViewerCountPublisher publisher;
  private final PresenceMetrics metrics;
  private final PresenceProperties properties;
  private final Clock clock;
  private final UsageEventRecorder usageEvents;
  private final RetryPairs retries;
  private final GuestRoomNaming guestRoomNaming;
  private final AtomicInteger addsInFlight = new AtomicInteger();
  private final AtomicLong resyncRequested = new AtomicLong();
  private volatile boolean stopping;
  private volatile long resyncCompleted;

  public PresenceService(
      PresenceRedisRepository repository,
      LocalSessionRegistry registry,
      ViewerCountPublisher publisher,
      PresenceMetrics metrics,
      PresenceProperties properties,
      Clock clock,
      UsageEventRecorder usageEvents,
      GuestRoomNaming guestRoomNaming) {
    this.repository = repository;
    this.registry = registry;
    this.publisher = publisher;
    this.metrics = metrics;
    this.properties = properties;
    this.clock = clock;
    this.usageEvents = usageEvents;
    this.guestRoomNaming = guestRoomNaming;
    this.retries = new RetryPairs(properties.retry().maxPairs());
    metrics.registry().gauge(PresenceMetrics.PREFIX + "retry.pending", retries, RetryPairs::size);
  }

  @Override
  public void onRoomSubscribed(String connectionId, UUID userId, String roomId) {
    try {
      addPair(roomId, connectionId, userId);
    } catch (SessionLifecycleStoppedException e) {
      throw e;
    } catch (RuntimeException e) {
      boolean transientFailure = TransientFailures.isTransient(e);
      metrics.hookFailed("add", transientFailure);
      if (transientFailure) {
        enqueue(List.of(new RetryPairs.Pair(roomId, connectionId)));
      } else {
        logError("add", roomId, e);
      }
      throw e;
    }
  }

  @Override
  public void onRoomReleased(String connectionId, UUID userId, String roomId) {
    onRoomReleased(connectionId, userId, roomId, null);
  }

  @Override
  public void onRoomReleased(String connectionId, UUID userId, String roomId, UsageContext usage) {
    releaseAll(List.of(new RetryPairs.Pair(roomId, connectionId)), usage);
  }

  @Override
  public void onDisconnected(String connectionId, UUID userId, Set<String> roomIds) {
    onDisconnected(connectionId, userId, roomIds, null);
  }

  @Override
  public void onDisconnected(
      String connectionId, UUID userId, Set<String> roomIds, UsageContext usage) {
    List<RetryPairs.Pair> pairs = new ArrayList<>(roomIds.size());
    for (String roomId : roomIds) {
      pairs.add(new RetryPairs.Pair(roomId, connectionId));
    }
    releaseAll(pairs, usage);
  }

  /**
   * 쌍을 로컬 표의 연결 종류대로 더하고, 그새 로컬 표에서 빠졌으면 뺀다 — 이미 있던 쌍이어도 다시 본다. 연결이 끊겼다 붙을 때 시간 제한으로 끝난 제거는 버려지고 뒤에
   * 보낸 추가만 다시 가는 일이 있어, 로컬 표에 없는 쌍이 Redis에만 남지 않게 한다. 표에 연결이 없으면(이미 닫힌 연결) 아무것도 부르지 않는다 — 끊김 훅이 두
   * 집계에서 뺀다.
   *
   * @throws SessionLifecycleStoppedException 종료 중
   */
  void addPair(String roomId, String connectionId, UUID userId) {
    AddResult.Outcome outcome;
    boolean guest;
    addsInFlight.incrementAndGet();
    try {
      if (stopping) {
        throw new SessionLifecycleStoppedException("접속 상태가 종료 중입니다");
      }
      Connection connection = registry.connection(connectionId).orElse(null);
      if (connection == null) {
        return;
      }
      guest = connection.guest();
      outcome =
          connection.chatOnly()
              ? addChatOnly(roomId, connectionId, userId)
              : addExtension(roomId, connectionId, userId, guest);
    } finally {
      addsInFlight.decrementAndGet();
    }
    if (guest && outcome != AddResult.Outcome.ROOM_ABSENT) {
      // 입장 없이 연결만 이어 가는 비회원도 그 방 이름이 보관 기한으로 사라지지 않게 한다.
      guestRoomNaming.refresh(roomId, userId);
    }
    if (outcome != AddResult.Outcome.ROOM_ABSENT && !registry.hasPair(connectionId, roomId)) {
      releaseAll(List.of(new RetryPairs.Pair(roomId, connectionId)), null);
    }
  }

  /**
   * 확장 연결 — 방장이 돌아와 유예를 지웠으면 세고, 사용자의 첫 연결이면 발행을 요청한다. 비회원 연결은 비회원으로 적는다 — 빈 방을 살리지 않고 방장 후보도 아니다.
   */
  private AddResult.Outcome addExtension(
      String roomId, String connectionId, UUID userId, boolean guest) {
    AddResult result =
        repository.add(roomId, connectionId, userId, guest, registry.instanceId(), clock.instant());
    if (result.graceResolved()) {
      metrics.graceOutcome("host-back", result.createdRoomGrace());
    }
    if (result.firstConnection()) {
      publisher.request(roomId);
    }
    return result.outcome();
  }

  /** 채팅 전용 연결 — 채팅 전용 집계에만 더하고, 사용자의 첫 채팅 전용 연결이면 발행을 요청한다(낼지는 참여자 변화분이 가린다). */
  private AddResult.Outcome addChatOnly(String roomId, String connectionId, UUID userId) {
    WebAddResult result =
        repository.addWeb(roomId, connectionId, userId, registry.instanceId(), clock.instant());
    if (result.firstConnection()) {
      publisher.request(roomId);
    }
    return result.outcome();
  }

  /**
   * 쌍을 확장 연결 집계, 채팅 전용 집계 차례로 뺀다 — 그 연결이 없는 쪽은 아무것도 바꾸지 않는다. 순간 장애는 그 자리에서 던진다(재시도가 두 쪽을 다시 뺀다). 그
   * 밖 예외는 뒤쪽까지 뺀 뒤 앞쪽 것을 던진다 — 종류를 몰라 두 쪽을 다 부르므로 상관없는 쪽 실패가 제 쪽 제거를 막지 않게 한다.
   *
   * @param usage 끊긴 연결의 기록 문맥 — 모르면 null이고 나감 사건을 남기지 않는다
   */
  void removePair(String roomId, String connectionId, UsageContext usage) {
    RuntimeException failure = null;
    try {
      removeExtension(roomId, connectionId, usage);
    } catch (RuntimeException e) {
      if (TransientFailures.isTransient(e)) {
        throw e;
      }
      failure = e;
    }
    try {
      removeChatOnly(roomId, connectionId, usage);
    } catch (RuntimeException e) {
      if (failure == null || TransientFailures.isTransient(e)) {
        throw e;
      }
      failure.addSuppressed(e);
    }
    if (failure != null) {
      throw failure;
    }
  }

  /** 확장 연결 — 방장 유예를 새로 걸었으면 세고, 사용자의 마지막 연결이면 발행을 요청한다. */
  private void removeExtension(String roomId, String connectionId, UsageContext usage) {
    Instant now = clock.instant();
    RemoveResult result = repository.remove(roomId, connectionId, registry.instanceId(), now);
    if (result.graceStarted()) {
      metrics.graceStarted(false, 1);
    }
    if (result.lastConnection()) {
      publisher.request(roomId);
    }
    recordLeave(usage, result.firstConnectedAt(), now);
  }

  /** 채팅 전용 연결 — 사용자의 마지막 채팅 전용 연결이면 발행을 요청한다. */
  private void removeChatOnly(String roomId, String connectionId, UsageContext usage) {
    Instant now = clock.instant();
    WebRemoveResult result = repository.removeWeb(roomId, connectionId, registry.instanceId(), now);
    if (result.lastConnection()) {
      publisher.request(roomId);
    }
    recordLeave(usage, result.firstConnectedAt(), now);
  }

  /**
   * 나감 사건 — 첫 연결 시각이 있고 문맥을 알며 시스템 계정이 아닐 때만. 서버 간 시계 차로 음수가 되면 0초로 남긴다.
   *
   * @param since 제거 스크립트가 꺼낸 첫 연결 시각 — 다른 연결이 남았거나 기록이 없으면 null
   */
  private void recordLeave(UsageContext usage, Instant since, Instant now) {
    if (since == null || usage == null || usage.systemAccount()) {
      return;
    }
    usageEvents.roomLeft(usage, Math.max(0, (now.toEpochMilli() - since.toEpochMilli()) / 1000));
  }

  /**
   * 쌍 하나를 로컬 표에 맞춘다 — 있으면 더하고(재확인 포함), 없으면 뺀 뒤 다시 보고 그새 생겼으면 더한다. 재시도·재동기화가 같은 규칙을 쓴다.
   *
   * @throws SessionLifecycleStoppedException 종료 중(더할 차례에)
   */
  void reconcile(String roomId, String connectionId) {
    Optional<UUID> user = localUser(roomId, connectionId);
    if (user.isPresent()) {
      addPair(roomId, connectionId, user.get());
      return;
    }
    removePair(roomId, connectionId, null);
    Optional<UUID> after = localUser(roomId, connectionId);
    if (after.isPresent()) {
      addPair(roomId, connectionId, after.get());
    }
  }

  private Optional<UUID> localUser(String roomId, String connectionId) {
    if (!registry.hasPair(connectionId, roomId)) {
      return Optional.empty();
    }
    return registry.connection(connectionId).map(Connection::userId);
  }

  /**
   * 재시도 목록을 한 틱 분량(최대 {@code retry.batch}쌍) 맞춘다. 쌍을 꺼낸 뒤 맞추고, 순간 장애면 도로 넣는다 — 맞추는 도중 같은 쌍이 새로 실패해
   * 들어와도 잃지 않는다. 그 밖 예외가 난 쌍은 다시 불러도 같으므로 버리고 ERROR로 남긴다.
   *
   * @return 순간 장애로 멈췄으면 false — 스윕이 그 틱을 끝낸다
   */
  boolean processRetries() {
    List<RetryPairs.Pair> head = retries.head(properties.retry().batch());
    for (RetryPairs.Pair pair : head) {
      retries.remove(pair);
      try {
        reconcile(pair.roomId(), pair.connectionId());
      } catch (SessionLifecycleStoppedException e) {
        requeue(pair);
        return false;
      } catch (RuntimeException e) {
        if (TransientFailures.isTransient(e)) {
          requeue(pair);
          return false;
        }
        logError("retry", pair.roomId(), e);
      }
    }
    retries.finishIfEmpty(PresenceService::retryCleared);
    return true;
  }

  private void releaseAll(List<RetryPairs.Pair> pairs, UsageContext usage) {
    for (int i = 0; i < pairs.size(); i++) {
      RetryPairs.Pair pair = pairs.get(i);
      try {
        removePair(pair.roomId(), pair.connectionId(), usage);
      } catch (RuntimeException e) {
        boolean transientFailure = TransientFailures.isTransient(e);
        metrics.hookFailed("remove", transientFailure);
        if (transientFailure) {
          enqueue(pairs.subList(i, pairs.size()));
          return;
        }
        logError("remove", pair.roomId(), e);
      }
    }
  }

  /** 처리하려고 꺼낸 쌍을 도로 넣는다 — 그 사이 같은 쌍이 새로 실패해 들어와 있었으면 하나로 합쳐진다. */
  private void requeue(RetryPairs.Pair pair) {
    if (retries.addAll(List.of(pair), PresenceService::retryStarted)) {
      overflowed();
    }
  }

  private void overflowed() {
    resyncRequested.incrementAndGet();
    metrics.retryOverflow();
    log.atWarn().setMessage("presence.retry").addKeyValue("state", "overflow").log();
  }

  /**
   * 실패한 쌍을 재시도 목록에 넣는다. 「시작」 WARN은 재시도 한 차례(목록이 빈 뒤 처음 넣을 때부터 목록을 다 비울 때까지)에 한 번이다 — 재시도가 쌍을 꺼내 목록이
   * 잠깐 비어 보여도 다시 찍지 않는다. 시작·비움 판정과 로그는 목록 잠금 안에서 한다.
   */
  private void enqueue(List<RetryPairs.Pair> pairs) {
    if (retries.addAll(pairs, PresenceService::retryStarted)) {
      overflowed();
    }
  }

  private static void retryStarted(int pending) {
    log.atWarn()
        .setMessage("presence.retry")
        .addKeyValue("state", "started")
        .addKeyValue("pending", pending)
        .log();
  }

  private static void retryCleared() {
    log.atInfo().setMessage("presence.retry").addKeyValue("state", "cleared").log();
  }

  private void logError(String op, String roomId, RuntimeException e) {
    log.atError()
        .setMessage("presence.hook.error")
        .addKeyValue("op", op)
        .addKeyValue("roomId", roomId)
        .addKeyValue("error", e.getClass().getName())
        .log();
  }

  /**
   * @return 재시도 목록이 넘쳐 재동기화를 기다리는지 — 끝난 재동기화가 본 넘침보다 뒤에 또 넘쳤으면 여전히 기다린다
   */
  boolean resyncPending() {
    return resyncRequested.get() > resyncCompleted;
  }

  /**
   * @return 지금까지의 넘침 번호 — 재동기화가 시작할 때 읽어 두고 끝나면 {@link #resyncDone(long)}에 넘긴다
   */
  long resyncMark() {
    return resyncRequested.get();
  }

  /**
   * 재동기화가 끝났다 — 시작 때 읽은 번호까지만 처리됐다고 적는다. 재동기화 도중 새로 넘친 것은 그대로 기다린다.
   *
   * @param mark 재동기화가 시작할 때 읽은 {@link #resyncMark()}
   */
  void resyncDone(long mark) {
    if (mark > resyncCompleted) {
      resyncCompleted = mark;
    }
  }

  /**
   * @return 재시도 목록의 쌍 수
   */
  int retryPending() {
    return retries.size();
  }

  /** 정지 표시를 켠다 — 이후 추가는 {@link SessionLifecycleStoppedException}이다. */
  void markStopping() {
    stopping = true;
  }

  /** 정지 표시를 끈다(다시 시작). */
  void resume() {
    stopping = false;
  }

  /**
   * @return 종료 중인지
   */
  boolean stopping() {
    return stopping;
  }

  /**
   * 이미 스크립트에 들어간 추가가 끝나기를 기다린다.
   *
   * @return 제한 안에 모두 끝났으면 true
   */
  boolean awaitAddsDone(Duration limit) {
    long deadline = System.nanoTime() + limit.toNanos();
    while (addsInFlight.get() > 0) {
      if (System.nanoTime() >= deadline) {
        return false;
      }
      try {
        TimeUnit.MILLISECONDS.sleep(10);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return false;
      }
    }
    return true;
  }
}
