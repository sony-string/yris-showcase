package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.profile.GuestRoomNaming;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Connection;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Pair;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.presence.PresenceTestProperties;
import com.yris.cowatch.presence.repository.AddResult;
import com.yris.cowatch.presence.repository.EnsureResult;
import com.yris.cowatch.presence.repository.HeartbeatResult;
import com.yris.cowatch.presence.repository.InstancePair;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.RemoveResult;
import com.yris.cowatch.presence.repository.WebAddResult;
import com.yris.cowatch.presence.repository.WebRemoveResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.data.redis.RedisConnectionFailureException;

/**
 * 재구축·재동기화 — 재동기화 대기 표시와, 두 일이 로컬 표의 연결 종류대로 쌍을 다시 쓰는지. 저장소·로컬 표는 대역이다.
 *
 * <p>표시 이름의 {@code FDH-344 케이스 n}은 {@code
 * yris-docs/story/fdh-344-확장-없이-채팅-참여/fdh-345-웹-연결-따로-세기/spec.md} §4 케이스 표 번호다.
 */
class PresenceRebuilderTest {

  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID OTHER = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final String SELF = "cw-000000000001";
  private static final String ROOM = "R1";

  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final LocalSessionRegistry registry = mock(LocalSessionRegistry.class);
  private final ViewerCountPublisher publisher = mock(ViewerCountPublisher.class);
  private final RoomAccess rooms = mock(RoomAccess.class);
  private final Clock clock = Clock.fixed(Instant.ofEpochMilli(1_790_000_000_000L), ZoneOffset.UTC);
  private final PresenceMetrics metrics = new PresenceMetrics(new SimpleMeterRegistry());

  @BeforeEach
  void stubDefaults() {
    when(registry.instanceId()).thenReturn(SELF);
    when(repository.removeWeb(anyString(), anyString(), anyString(), any()))
        .thenReturn(new WebRemoveResult(RemoveResult.Outcome.ABSENT, false));
  }

  private PresenceRebuilder rebuilder(PresenceService service) {
    return new PresenceRebuilder(service, repository, registry, rooms, publisher, metrics, clock);
  }

  /** 재구축 스레드를 띄워 일 하나를 맡기고 스레드가 빌 때까지 기다린 뒤 멈춘다. */
  private static void runOnce(PresenceRebuilder rebuilder, Runnable request) throws Exception {
    rebuilder.start();
    try {
      request.run();
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (!rebuilder.idle() && System.nanoTime() < deadline) {
        TimeUnit.MILLISECONDS.sleep(10);
      }
    } finally {
      rebuilder.stop();
    }
  }

  /** 로컬 표에 있는 연결 하나 — 그 방 쌍도 표에 있다. */
  private void local(String connectionId, UUID userId, boolean chatOnly) {
    Connection connection = mock(Connection.class);
    when(connection.userId()).thenReturn(userId);
    when(connection.chatOnly()).thenReturn(chatOnly);
    when(registry.connection(connectionId)).thenReturn(Optional.of(connection));
    when(registry.hasPair(connectionId, ROOM)).thenReturn(true);
  }

  @Test
  @DisplayName("재동기화가 Redis 쌍을 읽은 뒤 목록이 또 넘치면, 그 재동기화가 끝나도 재동기화 대기가 켜진 채다")
  void keepsOverflowThatHappensDuringResync() throws Exception {
    when(registry.pairs()).thenReturn(List.of());
    PresenceService service =
        new PresenceService(
            repository,
            registry,
            publisher,
            metrics,
            PresenceTestProperties.withRetryMaxPairs(1),
            clock,
            mock(UsageEventRecorder.class),
            mock(GuestRoomNaming.class));
    PresenceRebuilder rebuilder = rebuilder(service);
    when(repository.remove(anyString(), eq("c8"), anyString(), any()))
        .thenThrow(new RedisConnectionFailureException("down"));
    service.onDisconnected("c8", USER, new LinkedHashSet<>(List.of("R1", "R2")));
    assertThat(service.resyncPending()).isTrue();
    when(repository.instancePairs(SELF))
        .thenReturn(Set.of(new InstancePair("R1", "c8"), new InstancePair("R2", "c8")));
    when(repository.remove(anyString(), eq("c9"), anyString(), any()))
        .thenThrow(new RedisConnectionFailureException("blip"));
    AtomicBoolean overflowedAgain = new AtomicBoolean();
    when(repository.remove(anyString(), eq("c8"), anyString(), any()))
        .thenAnswer(
            invocation -> {
              if (overflowedAgain.compareAndSet(false, true)) {
                service.onDisconnected("c9", USER, new LinkedHashSet<>(List.of("R3", "R4")));
              }
              return new RemoveResult(RemoveResult.Outcome.REMOVED, true, 0, false, false);
            });

    runOnce(rebuilder, rebuilder::requestResync);

    assertThat(overflowedAgain).isTrue();
    assertThat(service.resyncPending()).isTrue();
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 15 — 재동기화는 확장·채팅 전용 색인의 쌍을 합쳐 로컬 표와 견주어, 채팅 전용 색인에만 있는 쌍은 두 쪽에서 빼고 로컬에만 있는 채팅 전용"
          + " 쌍은 addWeb으로 더하며 양쪽에 있는 쌍은 건드리지 않는다")
  void resyncsChatOnlyPairs() throws Exception {
    local("e1", USER, false);
    local("w2", OTHER, true);
    when(registry.pairs())
        .thenReturn(List.of(new Pair("e1", USER, ROOM), new Pair("w2", OTHER, ROOM)));
    when(repository.instancePairs(SELF)).thenReturn(Set.of(new InstancePair(ROOM, "e1")));
    when(repository.instanceWebPairs(SELF)).thenReturn(Set.of(new InstancePair(ROOM, "w9")));
    when(repository.remove(anyString(), anyString(), anyString(), any()))
        .thenReturn(new RemoveResult(RemoveResult.Outcome.ABSENT, false, 0, false, false));
    when(repository.removeWeb(eq(ROOM), eq("w9"), anyString(), any()))
        .thenReturn(new WebRemoveResult(RemoveResult.Outcome.REMOVED, true));
    when(repository.addWeb(anyString(), anyString(), any(), anyString(), any()))
        .thenReturn(new WebAddResult(AddResult.Outcome.ADDED, true));
    PresenceService service =
        new PresenceService(
            repository,
            registry,
            publisher,
            metrics,
            PresenceTestProperties.defaults(),
            clock,
            mock(UsageEventRecorder.class),
            mock(GuestRoomNaming.class));
    PresenceRebuilder rebuilder = rebuilder(service);

    runOnce(rebuilder, rebuilder::requestResync);

    verify(repository).remove(eq(ROOM), eq("w9"), anyString(), any());
    verify(repository).removeWeb(eq(ROOM), eq("w9"), anyString(), any());
    verify(repository).addWeb(eq(ROOM), eq("w2"), eq(OTHER), anyString(), any());
    verify(repository, never())
        .add(anyString(), anyString(), any(), anyBoolean(), anyString(), any());
    verify(repository, never()).remove(anyString(), eq("e1"), anyString(), any());
    verify(repository, never()).removeWeb(anyString(), eq("e1"), anyString(), any());
  }

  @Test
  @DisplayName(
      "FDH-344 케이스 16 — 생존 갱신이 MISSING이면 재구축이 로컬 표의 확장 쌍은 add, 채팅 전용 쌍은 addWeb으로 다시 쓴 뒤 타이머 확인·발행 요청을 한다")
  void rebuildsPairsByConnectionKind() throws Exception {
    local("e1", USER, false);
    local("w1", OTHER, true);
    when(registry.pairs())
        .thenReturn(List.of(new Pair("e1", USER, ROOM), new Pair("w1", OTHER, ROOM)));
    RoomSnapshot live = mock(RoomSnapshot.class);
    when(live.status()).thenReturn(RoomStatus.LIVE);
    when(rooms.find(ROOM)).thenReturn(Optional.of(live));
    when(repository.heartbeat(eq(SELF), any())).thenReturn(HeartbeatResult.MISSING);
    when(repository.add(anyString(), anyString(), any(), anyBoolean(), anyString(), any()))
        .thenReturn(new AddResult(AddResult.Outcome.ADDED, false, 1, false));
    when(repository.addWeb(anyString(), anyString(), any(), anyString(), any()))
        .thenReturn(new WebAddResult(AddResult.Outcome.ADDED, false));
    when(repository.ensureTimers(eq(ROOM), any()))
        .thenReturn(new EnsureResult(false, false, false));
    PresenceService service =
        new PresenceService(
            repository,
            registry,
            publisher,
            metrics,
            PresenceTestProperties.defaults(),
            clock,
            mock(UsageEventRecorder.class),
            mock(GuestRoomNaming.class));
    PresenceRebuilder rebuilder = rebuilder(service);
    InstanceHeartbeat heartbeat =
        new InstanceHeartbeat(
            repository, registry, rebuilder, PresenceTestProperties.defaults(), clock);

    runOnce(rebuilder, heartbeat::beatOnce);

    InOrder order = inOrder(repository, publisher);
    order.verify(repository).add(eq(ROOM), eq("e1"), eq(USER), eq(false), anyString(), any());
    order.verify(repository).addWeb(eq(ROOM), eq("w1"), eq(OTHER), anyString(), any());
    order.verify(repository).ensureTimers(eq(ROOM), any());
    order.verify(publisher).request(ROOM);
    verify(repository, never()).add(anyString(), eq("w1"), any(), anyBoolean(), anyString(), any());
    verify(repository, never()).addWeb(anyString(), eq("e1"), any(), anyString(), any());
  }
}
