package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.realtime.LocalSessionRegistry.Pair;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.AddResult;
import com.yris.cowatch.presence.repository.InstancePair;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.RemoveResult;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

/** 세션 수명 훅 — 추가·제거, 추가 뒤 재확인, 재시도 목록과 재동기화. 발행 요청은 세기만 하고 처리하지 않는다. */
class PresenceHookIntegrationTest extends PresenceIntegrationTestSupport {

  private static final String R4 = "r_00000000000070008000000000000104";
  private static final String R5 = "r_00000000000070008000000000000105";
  private static final String R6 = "r_00000000000070008000000000000106";
  private static final String R7 = "r_00000000000070008000000000000107";
  private static final String R8 = "r_00000000000070008000000000000108";

  @Autowired ApplicationContext context;

  private final List<AddResult> adds = new CopyOnWriteArrayList<>();
  private final List<RemoveResult> removes = new CopyOnWriteArrayList<>();

  @BeforeEach
  void recordScripts() {
    doNothing().when(publisher).request(anyString());
    adds.clear();
    removes.clear();
    doAnswer(
            invocation -> {
              AddResult result = (AddResult) invocation.callRealMethod();
              adds.add(result);
              return result;
            })
        .when(repository)
        .add(anyString(), anyString(), any(), anyBoolean(), anyString(), any());
    doAnswer(
            invocation -> {
              RemoveResult result = (RemoveResult) invocation.callRealMethod();
              removes.add(result);
              return result;
            })
        .when(repository)
        .remove(anyString(), anyString(), anyString(), any());
  }

  private String self() {
    return registry.instanceId();
  }

  private Map<Object, Object> users(String roomId) {
    return hash(roomKey(roomId, "users"));
  }

  @Nested
  @DisplayName("추가·제거")
  class AddRemove {

    @Test
    @DisplayName(
        "첫 연결은 연결 수·연결·서버 색인·방 색인을 쓰고 ADDED·첫 연결·접속 1을 돌려주며 확인 발행을 T+1000에 예약하고 발행을 한 번 요청한다")
    void addsFirstConnection() {
      subscribe("c1", U2, R1);

      assertThat(users(R1)).containsExactly(Map.entry(U2.toString(), "1"));
      assertThat(hash(roomKey(R1, "conns"))).containsExactly(Map.entry("c1", U2 + "|" + self()));
      assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceConns(self())))
          .containsExactly(R1 + "|c1");
      assertThat(redis.opsForSet().members(PresenceRedisKeys.ROOMS)).contains(R1);
      assertThat(adds).containsExactly(new AddResult(AddResult.Outcome.ADDED, true, 1, false));
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 1000));
      verify(publisher, times(1)).request(R1);
    }

    @Test
    @DisplayName("같은 사용자의 둘째 기기는 연결 수만 2가 되고 접속 수·발행 요청·예약은 그대로다")
    void countsSecondDevice() {
      subscribe("c2", U3, R1);
      redis.delete(PresenceRedisKeys.TIMERS);
      clearInvocations(publisher);

      subscribe("c3", U3, R1);

      assertThat(users(R1)).containsExactly(Map.entry(U3.toString(), "2"));
      assertThat(adds.getLast().viewerCount()).isEqualTo(1);
      verify(publisher, never()).request(anyString());
      assertThat(timer(TimerKind.VC, R1)).isNull();
    }

    @Test
    @DisplayName("같은 쌍을 다시 더하면 EXISTS이고 연결 수는 그대로다")
    void keepsExistingPair() {
      subscribe("c1", U2, R1);

      presence.onRoomSubscribed("c1", U2, R1);

      assertThat(adds.getLast().outcome()).isEqualTo(AddResult.Outcome.EXISTS);
      assertThat(users(R1)).containsExactly(Map.entry(U2.toString(), "1"));
    }

    @Test
    @DisplayName("두 기기 중 하나를 해제하면 연결 수만 1로 줄고 발행을 요청하지 않는다")
    void releasesOneOfTwoDevices() {
      subscribe("c2", U3, R1);
      subscribe("c3", U3, R1);
      clearInvocations(publisher);

      release("c2", U3, R1);

      assertThat(users(R1)).containsExactly(Map.entry(U3.toString(), "1"));
      verify(publisher, never()).request(anyString());
    }

    @Test
    @DisplayName("사용자의 마지막 연결이 끊기면 그 사용자가 빠지고 마지막 연결로 발행을 요청하며 예약을 걸고, 남은 사람이 있어 빈 방 원소는 없다")
    void releasesLastConnection() {
      subscribe("c2", U2, R1);
      subscribe("c3", U3, R1);
      redis.delete(PresenceRedisKeys.TIMERS);
      clearInvocations(publisher);

      LocalTables.disconnect(registry, "c3");
      presence.onDisconnected("c3", U3, Set.of(R1));

      assertThat(users(R1)).containsExactly(Map.entry(U2.toString(), "1"));
      assertThat(removes.getLast().lastConnection()).isTrue();
      verify(publisher, times(1)).request(R1);
      assertThat(timer(TimerKind.VC, R1)).isEqualTo((double) (T + 1000));
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    }

    @Test
    @DisplayName("모르는 쌍을 해제하면 ABSENT이고 연결 수가 그대로다")
    void ignoresUnknownPair() {
      subscribe("c1", U2, R1);

      presence.onRoomReleased("c9", U2, R1);

      assertThat(removes.getLast().outcome()).isEqualTo(RemoveResult.Outcome.ABSENT);
      assertThat(users(R1)).containsExactly(Map.entry(U2.toString(), "1"));
    }

    @Test
    @DisplayName("한 연결이 두 방을 구독한 채 끊기면 방마다 제거해 두 방 모두 비고 빈 방 원소가 T+60000에 걸린다")
    void disconnectsFromTwoRooms() {
      openRoom(R4, U1, 0);
      subscribe("c1", U2, R1);
      subscribe("c1", U2, R4);
      removes.clear();

      LocalTables.disconnect(registry, "c1");
      presence.onDisconnected("c1", U2, Set.of(R1, R4));

      assertThat(removes).hasSize(2);
      assertThat(users(R1)).isEmpty();
      assertThat(users(R4)).isEmpty();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 60_000));
      assertThat(timer(TimerKind.EMPTY, R4)).isEqualTo((double) (T + 60_000));
    }

    @Test
    @DisplayName("한 방만 해제하면 그 방에서만 빠지고 다른 방은 그대로다")
    void releasesOnlyThatRoom() {
      openRoom(R4, U1, 0);
      subscribe("c1", U2, R1);
      subscribe("c1", U2, R4);

      release("c1", U2, R1);

      assertThat(users(R1)).isEmpty();
      assertThat(users(R4)).containsExactly(Map.entry(U2.toString(), "1"));
    }

    @Test
    @DisplayName("방 상태가 없는 끝난 방을 구독하면 ROOM_ABSENT로 예외 없이 끝나고 그 방의 키·원소·색인이 생기지 않는다")
    void skipsEndedRoom() {
      subscribe("c1", U2, R3);

      assertThat(adds.getLast().outcome()).isEqualTo(AddResult.Outcome.ROOM_ABSENT);
      assertThat(redis.keys("cowatch:presence:room:" + R3 + ":*")).isEmpty();
      assertThat(redis.opsForSet().members(PresenceRedisKeys.ROOMS)).doesNotContain(R3);
      assertThat(timer(TimerKind.EMPTY, R3)).isNull();
    }

    @Test
    @DisplayName("방 상태가 사라진 방의 쌍을 해제하면 연결·연결 수에서 빠지고 원소는 걸리지 않는다")
    void releasesFromEndedRoom() {
      openRoom(R4, U1, 0);
      subscribe("c1", U2, R4);
      redis.delete(PresenceRedisKeys.roomInfo(R4));
      redis.delete(PresenceRedisKeys.TIMERS);

      release("c1", U2, R4);

      assertThat(hash(roomKey(R4, "conns"))).isEmpty();
      assertThat(users(R4)).isEmpty();
      assertThat(redis.opsForZSet().range(PresenceRedisKeys.TIMERS, 0, -1)).isEmpty();
    }

    @Test
    @DisplayName("스레드 넷이 사용자 셋·연결 다섯·방 둘로 구독·해제 훅을 1,000번 섞어도 연결 수 불변식이 지켜지고 Redis 쌍이 로컬 표와 같다")
    void keepsInvariantsUnderRace() throws Exception {
      openRoom(R4, U1, 0);
      List<UUID> users = List.of(U1, U2, U3);
      List<String> rooms = List.of(R1, R4);
      Object[] locks = new Object[5];
      for (int i = 0; i < 5; i++) {
        locks[i] = new Object();
      }
      CountDownLatch start = new CountDownLatch(1);
      List<Callable<Void>> workers = new ArrayList<>();
      for (int w = 0; w < 4; w++) {
        Random random = new Random(w);
        workers.add(
            () -> {
              start.await();
              for (int i = 0; i < 250; i++) {
                int conn = random.nextInt(5);
                String room = rooms.get(random.nextInt(2));
                UUID user = users.get(conn % 3);
                synchronized (locks[conn]) {
                  if (random.nextBoolean()) {
                    subscribe("c" + conn, user, room);
                  } else {
                    release("c" + conn, user, room);
                  }
                }
              }
              return null;
            });
      }
      try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
        List<Future<Void>> futures = new ArrayList<>();
        for (Callable<Void> worker : workers) {
          futures.add(pool.submit(worker));
        }
        start.countDown();
        for (Future<Void> future : futures) {
          future.get();
        }
      }

      Set<InstancePair> redisPairs = repository.instancePairs(self());
      Set<InstancePair> localPairs = new HashSet<>();
      for (Pair pair : registry.pairs()) {
        localPairs.add(new InstancePair(pair.roomId(), pair.connectionId()));
      }
      assertThat(redisPairs).isEqualTo(localPairs);
      for (String room : rooms) {
        Map<Object, Object> conns = hash(roomKey(room, "conns"));
        Map<Object, Object> counts = users(room);
        for (UUID user : users) {
          long expected =
              conns.values().stream().filter(v -> v.toString().startsWith(user + "|")).count();
          Object actual = counts.get(user.toString());
          assertThat(actual == null ? 0 : Long.parseLong(actual.toString()))
              .as("%s %s", room, user)
              .isEqualTo(expected);
        }
        assertThat(counts.values()).allMatch(v -> Long.parseLong(v.toString()) > 0);
      }
    }
  }

  @Nested
  @DisplayName("재확인·실패")
  class Failures {

    @Test
    @DisplayName("로컬 표 등록 뒤 추가 직전에 쌍이 빠지면 ADDED 뒤 재확인이 제거를 한 번 불러 연결이 남지 않는다")
    void removesPairLeftDuringAdd() throws Exception {
      CountDownLatch beforeAdd = new CountDownLatch(1);
      CountDownLatch left = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                beforeAdd.countDown();
                left.await(5, TimeUnit.SECONDS);
                AddResult result = (AddResult) invocation.callRealMethod();
                adds.add(result);
                return result;
              })
          .when(repository)
          .add(eq(R1), eq("c4"), any(), anyBoolean(), anyString(), any());
      ExecutorService hookThread = Executors.newSingleThreadExecutor();
      try {
        Future<?> hook = hookThread.submit(() -> subscribe("c4", U3, R1));
        assertThat(beforeAdd.await(5, TimeUnit.SECONDS)).isTrue();
        LocalTables.release(registry, "c4", R1);
        left.countDown();
        hook.get(5, TimeUnit.SECONDS);
      } finally {
        hookThread.shutdownNow();
      }

      assertThat(adds).extracting(AddResult::outcome).containsExactly(AddResult.Outcome.ADDED);
      verify(repository, times(1)).remove(eq(R1), eq("c4"), anyString(), any());
      assertThat(hash(roomKey(R1, "conns"))).doesNotContainKey("c4");
    }

    @Test
    @DisplayName("추가가 시간 초과면 훅이 그 예외를 던지고 쌍을 재시도 목록에 넣으며, 로컬 표에서 빠진 뒤의 틱이 제거(ABSENT)로 목록을 비운다")
    void retriesFailedAdd() {
      doThrow(new QueryTimeoutException("redis timeout"))
          .when(repository)
          .add(eq(R1), eq("c5"), any(), anyBoolean(), anyString(), any());
      LocalTables.subscribe(registry, "c5", U2, R1);

      assertThatThrownBy(() -> presence.onRoomSubscribed("c5", U2, R1))
          .isInstanceOf(DataAccessException.class);
      assertThat(presence.retryPending()).isEqualTo(1);
      LocalTables.release(registry, "c5", R1);
      doCallRealMethod()
          .when(repository)
          .add(eq(R1), eq("c5"), any(), anyBoolean(), anyString(), any());
      removes.clear();

      sweeper.sweepOnce();

      assertThat(removes)
          .extracting(RemoveResult::outcome)
          .containsExactly(RemoveResult.Outcome.ABSENT);
      assertThat(presence.retryPending()).isZero();
    }

    @Test
    @DisplayName("추가가 스크립트 오류면 같은 예외를 던지고 재시도 목록에 넣지 않으며 hook.failed{add, other}를 센다")
    void rethrowsScriptError() {
      double before = counter("yris.presence.hook.failed", "op", "add", "kind", "other");
      RedisSystemException error =
          new RedisSystemException("ERR script", new IllegalStateException());
      doThrow(error)
          .when(repository)
          .add(eq(R1), eq("c5"), any(), anyBoolean(), anyString(), any());
      LocalTables.subscribe(registry, "c5", U2, R1);

      assertThatThrownBy(() -> presence.onRoomSubscribed("c5", U2, R1)).isSameAs(error);

      assertThat(presence.retryPending()).isZero();
      assertThat(counter("yris.presence.hook.failed", "op", "add", "kind", "other"))
          .isEqualTo(before + 1);
    }

    @Test
    @DisplayName("끊김 중 한 방의 제거만 스크립트 오류면 예외 없이 그 방만 ERROR 한 줄을 남기고 다음 방 제거를 잇는다")
    void continuesAfterScriptErrorOnRelease() {
      openRoom(R4, U1, 0);
      subscribe("c1", U2, R1);
      subscribe("c1", U2, R4);
      doThrow(new RedisSystemException("ERR script", new IllegalStateException()))
          .when(repository)
          .remove(eq(R1), eq("c1"), anyString(), any());
      LocalTables.disconnect(registry, "c1");

      try (CapturedLogs logs = CapturedLogs.of(PresenceService.class)) {
        presence.onDisconnected("c1", U2, new LinkedHashSet<>(List.of(R1, R4)));

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("ERROR");
                  assertThat(event.message()).isEqualTo("presence.hook.error");
                  assertThat(event.keyValues()).containsEntry("roomId", R1);
                });
      }
      assertThat(presence.retryPending()).isZero();
      assertThat(users(R4)).isEmpty();
    }

    @Test
    @DisplayName(
        "제거가 연결 실패면 훅은 예외 없이 쌍을 목록에 넣고(게이지 1), Redis가 돌아온 뒤 시각 S의 틱이 제거해 빈 방 원소를 S+60000에 건다")
    void retriesFailedRemove() {
      subscribe("c1", U2, R1);
      doThrow(new RedisConnectionFailureException("redis down"))
          .doCallRealMethod()
          .when(repository)
          .remove(eq(R1), eq("c1"), anyString(), any());
      LocalTables.disconnect(registry, "c1");

      presence.onDisconnected("c1", U2, Set.of(R1));

      assertThat(gauge("yris.presence.retry.pending")).isEqualTo(1);
      clock.setMillis(T + 5000);
      sweeper.sweepOnce();
      assertThat(users(R1)).isEmpty();
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 5000 + 60_000));
      assertThat(gauge("yris.presence.retry.pending")).isZero();
    }

    @Test
    @DisplayName("목록에 있는 쌍이 그 사이 다시 구독돼 로컬 표에 있으면 틱은 추가(EXISTS)로 맞추고 연결이 남으며 목록을 비운다")
    void readdsResubscribedPair() {
      subscribe("c1", U2, R1);
      doThrow(new RedisConnectionFailureException("redis down"))
          .doCallRealMethod()
          .when(repository)
          .remove(eq(R1), eq("c1"), anyString(), any());
      release("c1", U2, R1);
      LocalTables.subscribe(registry, "c1", U2, R1);
      adds.clear();

      sweeper.sweepOnce();

      assertThat(adds).extracting(AddResult::outcome).containsExactly(AddResult.Outcome.EXISTS);
      assertThat(hash(roomKey(R1, "conns"))).containsKey("c1");
      assertThat(presence.retryPending()).isZero();
    }

    @Test
    @DisplayName("목록에 50쌍이 있는 채 Redis가 멈추면 틱의 재시도는 Redis를 한 번 부르고 멈추며 목록은 그대로다")
    void stopsRetriesWhenRedisIsDown() {
      for (int i = 0; i < 50; i++) {
        doThrow(new RedisConnectionFailureException("redis down"))
            .when(repository)
            .remove(eq(R1), eq("r" + i), anyString(), any());
        presence.onRoomReleased("r" + i, U2, R1);
      }
      assertThat(presence.retryPending()).isEqualTo(50);
      for (int i = 0; i < 50; i++) {
        doCallRealMethod().when(repository).remove(eq(R1), eq("r" + i), anyString(), any());
      }
      clearInvocations(repository);

      TestcontainersConfiguration.pauseRedis();
      try {
        sweeper.sweepOnce();
      } finally {
        TestcontainersConfiguration.unpauseRedis();
      }

      verify(repository, times(1)).remove(anyString(), anyString(), anyString(), any());
      assertThat(presence.retryPending()).isEqualTo(50);
    }

    @Test
    @DisplayName("다섯 방을 구독한 연결이 끊길 때 첫 제거가 실패하면 Redis 호출은 한 번이고 다섯 쌍이 모두 목록에 들어가며 예외가 없다")
    void queuesRemainingPairsAfterFirstFailure() {
      List<String> rooms = List.of(R4, R5, R6, R7, R8);
      for (String room : rooms) {
        openRoom(room, U1, 0);
        subscribe("c1", U2, room);
      }
      doThrow(new RedisConnectionFailureException("redis down"))
          .when(repository)
          .remove(anyString(), eq("c1"), anyString(), any());
      clearInvocations(repository);
      LocalTables.disconnect(registry, "c1");

      presence.onDisconnected("c1", U2, new LinkedHashSet<>(rooms));

      verify(repository, times(1)).remove(anyString(), anyString(), anyString(), any());
      assertThat(presence.retryPending()).isEqualTo(5);
    }
  }

  @Nested
  @DisplayName("목록 넘침과 재동기화")
  class Resync {

    @Test
    @DisplayName(
        "목록 상한 3을 넘기면 목록을 비우고 재동기화해 Redis에만 있는 쌍 넷은 빼고 로컬에만 있는 쌍 하나는 더하며, 양쪽에 있는 쌍·생존 원소는 건드리지 않는다")
    void resyncsOnlyDifferences() {
      openRoom(R4, U1, 0);
      PresenceProperties properties =
          PresenceBundle.withRetryMaxPairs(context.getBean(PresenceProperties.class), 3);
      PresenceRedisRepository spied = spy(new PresenceRedisRepository(redis, properties));
      try (PresenceBundle server = PresenceBundle.create(context, properties, spied)) {
        String instance = server.instanceId();
        LocalTables.subscribe(server.registry, "c1", U2, R1);
        LocalTables.subscribe(server.registry, "c4", U3, R4);
        spied.add(R1, "c1", U2, instance, clock.instant());
        for (String conn : List.of("c5", "c6", "c7", "c8")) {
          spied.add(R1, conn, UUID.randomUUID(), instance, clock.instant());
        }
        spied.heartbeat(instance, clock.instant());
        double overflowBefore = counter("yris.presence.retry.overflow");
        for (String conn : List.of("c5", "c6", "c7", "c8")) {
          doThrow(new RedisConnectionFailureException("redis down"))
              .doCallRealMethod()
              .when(spied)
              .remove(eq(R1), eq(conn), anyString(), any());
          server.service.onRoomReleased(conn, UUID.randomUUID(), R1);
        }
        double resyncBefore = counter("yris.presence.rebuild", "trigger", "resync");
        assertThat(server.service.retryPending()).isZero();
        assertThat(server.service.resyncPending()).isTrue();
        clearInvocations(spied);

        server.sweeper.sweepOnce();
        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .until(() -> !server.service.resyncPending() && server.rebuilder.idle());

        for (String conn : List.of("c5", "c6", "c7", "c8")) {
          verify(spied, times(1)).remove(eq(R1), eq(conn), anyString(), any());
        }
        verify(spied, times(1)).add(eq(R4), eq("c4"), eq(U3), anyBoolean(), anyString(), any());
        verify(spied, never()).add(eq(R1), eq("c1"), any(), anyBoolean(), anyString(), any());
        verify(spied, never()).remove(eq(R1), eq("c1"), anyString(), any());
        verify(spied, never()).deadInstance(anyString(), any());
        verify(spied, never()).cleanOwnInstance(anyString(), any());
        assertThat(redis.opsForZSet().score(PresenceRedisKeys.INSTANCES, instance)).isNotNull();
        assertThat(spied.instancePairs(instance))
            .containsExactlyInAnyOrder(new InstancePair(R1, "c1"), new InstancePair(R4, "c4"));
        assertThat(users(R1)).containsEntry(U2.toString(), "1");
        assertThat(counter("yris.presence.retry.overflow")).isEqualTo(overflowBefore + 1);
        assertThat(counter("yris.presence.rebuild", "trigger", "resync"))
            .isEqualTo(resyncBefore + 1);
      }
    }
  }
}
