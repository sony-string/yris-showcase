package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.room.RoomMember;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.MemberDiff;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.presence.repository.VcLockResult;
import com.yris.cowatch.room.service.LobbyViewerCount;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * 시청자 수·참여자 변화분 발행 — 2초 잠금을 잡은 서버만 Redis 현재 값으로 {@code room.viewer-count}와 로비 시청자 수를 함께 낸다.
 *
 * <ul>
 *   <li>요청 경로: 훅·재시도·재구축이 요청하면 전용 발행 실행기에서 처리한다. 같은 방 요청이 대기 중이면 합친다(가장 이른 요청 시각을 남긴다). 실행기가 거절하면
 *       버린다 — 스크립트가 걸어 둔 예약을 스윕이 잇는다
 *   <li>스윕 경로: 마감이 지난 {@code vc:} 원소를 스윕 스레드에서 처리한다. 바뀐 것이 없거나 방이 끝났으면 읽은 점수 그대로일 때만 원소를 지운다
 * </ul>
 *
 * <p>처리 순서: 잠금 → 못 잡으면 끝(원소는 잠금이 풀릴 때로 미뤄졌다) → 변화분 → 바뀌었으면 들어온 사람 닉네임 해소 → 목록 버전이 그대로일 때만 방 이벤트와 로비
 * 갱신. 발행·로비 갱신 실패는 지표만 남긴다. 발행은 로그를 남기지 않는다.
 *
 * <p>실행기는 빈이 아니다 — 접속 상태 수명 빈이 {@link #start()}·{@link #stop()}을 부른다. 멈출 때 대기열은 버린다.
 */
@Component
public class ViewerCountPublisher {

  static final String EVENT_TYPE = "room.viewer-count";

  private final PresenceRedisRepository repository;
  private final LocalSessionRegistry registry;
  private final RoomEventBus events;
  private final LobbyViewerCount lobby;
  private final DisplayNameResolver names;
  private final PresenceMetrics metrics;
  private final PresenceProperties properties;
  private final Clock clock;
  private final Map<String, Instant> waiting = new ConcurrentHashMap<>();
  private volatile ThreadPoolExecutor executor;

  public ViewerCountPublisher(
      PresenceRedisRepository repository,
      LocalSessionRegistry registry,
      RoomEventBus events,
      LobbyViewerCount lobby,
      DisplayNameResolver names,
      PresenceMetrics metrics,
      PresenceProperties properties,
      Clock clock) {
    this.repository = repository;
    this.registry = registry;
    this.events = events;
    this.lobby = lobby;
    this.names = names;
    this.metrics = metrics;
    this.properties = properties;
    this.clock = clock;
  }

  /** 그 방 발행을 요청한다 — 대기 중인 같은 방 요청이 있으면 합친다. 멈춘 동안이면 버린다. */
  public void request(String roomId) {
    ThreadPoolExecutor current = executor;
    if (current == null) {
      return;
    }
    Instant requestedAt = clock.instant();
    if (waiting.putIfAbsent(roomId, requestedAt) != null) {
      return;
    }
    try {
      current.execute(() -> runRequest(roomId));
    } catch (RejectedExecutionException e) {
      waiting.remove(roomId, requestedAt);
      metrics.viewerCountDropped("rejected");
    }
  }

  private void runRequest(String roomId) {
    Instant requestedAt = waiting.remove(roomId);
    try {
      publish(roomId, requestedAt, null);
    } catch (RuntimeException e) {
      // 요청 경로의 실패는 버린다 — 스크립트가 걸어 둔 예약을 스윕이 잇는다.
    }
  }

  /**
   * 스윕 경로 — 마감이 지난 {@code vc:} 원소 하나를 처리한다. 예외는 그대로 던진다(스윕이 순간 장애면 틱을 끝낸다).
   *
   * @param readScore 스윕이 읽은 원소 점수
   */
  String processDue(String roomId, String readScore) {
    return publish(roomId, null, readScore);
  }

  /**
   * @return 처리 결과 — {@code busy}·{@code absent}·{@code unchanged}·{@code stale_version}·{@code
   *     published}
   */
  private String publish(String roomId, Instant requestedAt, String readScore) {
    Instant now = clock.instant();
    if (repository.viewerCountLock(roomId, registry.instanceId(), now) == VcLockResult.BUSY) {
      return "busy";
    }
    MemberDiff diff = repository.memberDiff(roomId, now);
    switch (diff.outcome()) {
      case ABSENT -> {
        if (readScore != null) {
          repository.timerDone(TimerKind.VC, roomId, readScore);
          metrics.viewerCountDropped("absent");
        }
        return "absent";
      }
      case UNCHANGED -> {
        if (readScore != null) {
          repository.timerDone(TimerKind.VC, roomId, readScore);
        }
        return "unchanged";
      }
      case CHANGED -> {
        // 아래에서 발행한다.
      }
    }
    List<RoomMember> joined = joinedMembers(roomId, diff);
    Long current = repository.currentMemberVersion(roomId);
    if (current == null || current != diff.version()) {
      metrics.viewerCountDropped("stale-version");
      return "stale_version";
    }
    ViewerCountPayload payload =
        new ViewerCountPayload(
            diff.viewerCount(),
            diff.version(),
            diff.hostUserId(),
            diff.hostVersion(),
            joined,
            diff.left(),
            diff.closingAt() == null ? null : EventEnvelope.at(diff.closingAt()));
    try {
      events.publish(roomId, "room", EVENT_TYPE, payload);
      metrics.viewerCountPublished();
    } catch (RuntimeException e) {
      metrics.viewerCountFailed("bus");
    }
    try {
      lobby.update(roomId, diff.viewerCount());
    } catch (RuntimeException e) {
      metrics.viewerCountFailed("lobby");
    }
    if (requestedAt != null) {
      metrics.viewerCountDelay(Duration.between(requestedAt, clock.instant()));
    }
    return "published";
  }

  private List<RoomMember> joinedMembers(String roomId, MemberDiff diff) {
    if (diff.joined().isEmpty()) {
      return List.of();
    }
    Map<UUID, DisplayName> resolved = names.resolve(roomId, new HashSet<>(diff.joined()));
    List<RoomMember> joined = new ArrayList<>(diff.joined().size());
    for (UUID userId : diff.joined()) {
      DisplayName name = resolved.get(userId);
      joined.add(
          new RoomMember(
              userId,
              name == null ? null : name.nickname(),
              name == null ? null : name.nicknameCode(),
              userId.equals(diff.hostUserId())));
    }
    return List.copyOf(joined);
  }

  /** 발행 실행기를 만든다. */
  void start() {
    PresenceProperties.Publish settings = properties.publish();
    executor =
        new ThreadPoolExecutor(
            settings.threads(),
            settings.threads(),
            0,
            TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(settings.queue()),
            Thread.ofPlatform().name("presence-publish-", 1).daemon().factory());
  }

  /**
   * 대기·진행 중인 요청이 없어질 때까지 기다린다 — 요청은 실행기에 넣기 전에 대기 표에 오르고 처리가 시작된 뒤에 빠지므로 셋 중 하나는 늘 보인다.
   *
   * @return 제한 안에 비었으면 true
   */
  boolean awaitIdle(Duration limit) {
    long deadline = System.nanoTime() + limit.toNanos();
    while (busy()) {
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

  private boolean busy() {
    ThreadPoolExecutor current = executor;
    return !waiting.isEmpty()
        || (current != null && (current.getActiveCount() > 0 || !current.getQueue().isEmpty()));
  }

  /** 발행 실행기를 닫는다 — 대기열은 버린다(예약이 다른 서버 스윕으로 잇는다). */
  void stop() {
    ThreadPoolExecutor current = executor;
    executor = null;
    if (current != null) {
      current.shutdownNow();
    }
    waiting.clear();
  }
}
