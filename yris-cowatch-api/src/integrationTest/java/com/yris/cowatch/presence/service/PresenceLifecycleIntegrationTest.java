package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.common.realtime.RealtimeLifecycle;
import com.yris.cowatch.common.realtime.SessionLifecycleStoppedException;
import com.yris.cowatch.presence.PresenceProbes.Published;
import com.yris.cowatch.presence.config.PresenceProperties;
import com.yris.cowatch.presence.repository.AddResult;
import com.yris.cowatch.presence.repository.DeadInstanceResult;
import com.yris.cowatch.presence.repository.HeartbeatResult;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.TimerKind;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/**
 * 생존 갱신·재구축·종료 — 첫 갱신, 원소를 잃은 뒤 재구축, 정리 도중 돌아온 서버, Redis 비움, 재구축 중 끊김·끝난 방·방 찾기 실패, 스윕과 갱신 분리, 종료
 * 정리, 명령 시간 제한.
 */
class PresenceLifecycleIntegrationTest extends PresenceIntegrationTestSupport {

  /** 서버 간 브리지 수명 단계 — 브리지 슬라이스가 쓸 값. 접속 상태는 이보다 늦게 멈춘다. */
  private static final int BRIDGE_PHASE = 2147481983;

  @Autowired ApplicationContext context;

  private ExecutorService side;

  @BeforeEach
  void prepare() {
    side = Executors.newCachedThreadPool();
  }

  @AfterEach
  void stopSide() {
    side.shutdownNow();
  }

  private PresenceProperties properties() {
    return context.getBean(PresenceProperties.class);
  }

  private void await(CountDownLatch latch) throws InterruptedException {
    assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
  }

  private Map<Object, Object> users(String roomId) {
    return hash(roomKey(roomId, "users"));
  }

  private Double instanceScore(String instanceId) {
    return redis.opsForZSet().score(PresenceRedisKeys.INSTANCES, instanceId);
  }

  @Nested
  @DisplayName("생존 갱신")
  class Heartbeat {

    @Test
    @DisplayName("갱신은 생존 원소를 지금 시각으로 적고, 원소를 잃은 뒤의 갱신은 MISSING으로 재구축을 한 번 낸다")
    void rebuildsWhenMissing() {
      // 저장소는 같은 문맥의 다른 서버 묶음(다른 테스트가 주기 갱신을 켠 것)도 부른다 — 이 서버의 갱신만 센다.
      List<HeartbeatResult> beats = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                HeartbeatResult result = (HeartbeatResult) invocation.callRealMethod();
                if (registry.instanceId().equals(invocation.getArgument(0))) {
                  beats.add(result);
                }
                return result;
              })
          .when(repository)
          .heartbeat(anyString(), any());
      heartbeat.beatOnce();
      assertThat(instanceScore(registry.instanceId())).isEqualTo((double) T);
      double before = counter("yris.presence.rebuild", "trigger", "missing");

      heartbeat.beatOnce();
      assertThat(counter("yris.presence.rebuild", "trigger", "missing")).isEqualTo(before);
      redis.opsForZSet().remove(PresenceRedisKeys.INSTANCES, registry.instanceId());
      heartbeat.beatOnce();
      awaitRebuild(rebuilder);

      assertThat(beats).endsWith(HeartbeatResult.OK, HeartbeatResult.MISSING);
      assertThat(counter("yris.presence.rebuild", "trigger", "missing")).isEqualTo(before + 1);
    }
  }

  @Nested
  @DisplayName("돌아온 서버")
  class ReturningServer {

    @Test
    @DisplayName("45초 멈췄다 정리된 뒤 돌아온 서버는 MISSING으로 재구축해 두 쌍을 다시 더하고, 방장이 돌아와 유예와 빈 방 원소가 없어진다")
    void rebuildsAfterBeingCleaned() {
      try (PresenceBundle i2 = PresenceBundle.create(context, properties(), repository)) {
        LocalTables.subscribe(i2.registry, "c7", U1, R1);
        i2.service.onRoomSubscribed("c7", U1, R1);
        LocalTables.subscribe(i2.registry, "c8", U3, R1);
        i2.service.onRoomSubscribed("c8", U3, R1);
        // 비운 Redis의 첫 갱신은 MISSING이라 재구축이 돈다 — 그것이 끝난 뒤에 30초 침묵을 흉내 낸다.
        i2.heartbeat.beatOnce();
        awaitRebuild(i2.rebuilder);
        clock.setMillis(T + 30_001);
        sweeper.sweepOnce();
        assertThat(users(R1)).isEmpty();
        assertThat(hash(roomKey(R1, "host-grace"))).containsEntry("absentHost", U1.toString());

        clock.setMillis(T + 45_000);
        i2.heartbeat.beatOnce();
        awaitRebuild(i2.rebuilder);
      }

      assertThat(users(R1))
          .containsExactlyInAnyOrderEntriesOf(Map.of(U1.toString(), "1", U3.toString(), "1"));
      assertThat(hash(roomKey(R1, "host-grace"))).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    }

    @Test
    @DisplayName(
        "조각 정리 도중 돌아온 서버는 점수가 20초보다 오래돼 MISSING으로 재구축(200 ADDED·250 EXISTS)하고, 정리하던 서버는 그 서버를 더 고르지 않는다")
    void rebuildsWhenReturningDuringCleanup() throws Exception {
      roomAccess.find(R2);
      PresenceRedisRepository returningRepository =
          spy(new PresenceRedisRepository(redis, properties()));
      List<AddResult> adds = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                AddResult result = (AddResult) invocation.callRealMethod();
                adds.add(result);
                return result;
              })
          .when(returningRepository)
          .add(anyString(), anyString(), any(), anyBoolean(), anyString(), any());
      List<HeartbeatResult> beats = new CopyOnWriteArrayList<>();
      doAnswer(
              invocation -> {
                HeartbeatResult result = (HeartbeatResult) invocation.callRealMethod();
                beats.add(result);
                return result;
              })
          .when(returningRepository)
          .heartbeat(anyString(), any());

      try (PresenceBundle i2 = PresenceBundle.create(context, properties(), returningRepository)) {
        String dead = i2.instanceId();
        Set<String> localPairs = new HashSet<>();
        for (String roomId : List.of(R1, R2)) {
          for (int n = 0; n < 225; n++) {
            String connectionId = roomId + "-c" + n;
            UUID userId = UUID.randomUUID();
            LocalTables.subscribe(i2.registry, connectionId, userId, roomId);
            repository.add(roomId, connectionId, userId, dead, at(0));
            localPairs.add(roomId + "|" + connectionId);
          }
        }
        redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, dead, T);
        List<DeadInstanceResult> slices = new CopyOnWriteArrayList<>();
        CountDownLatch firstSlice = new CountDownLatch(1);
        CountDownLatch returned = new CountDownLatch(1);
        doAnswer(
                invocation -> {
                  DeadInstanceResult result = (DeadInstanceResult) invocation.callRealMethod();
                  slices.add(result);
                  if (slices.size() == 1) {
                    firstSlice.countDown();
                    returned.await(5, TimeUnit.SECONDS);
                  }
                  return result;
                })
            .when(repository)
            .deadInstance(eq(dead), any());
        clock.setMillis(T + 30_001);

        Future<?> cleaning = side.submit(sweeper::sweepOnce);
        await(firstSlice);
        clock.setMillis(T + 31_000);
        i2.heartbeat.beatOnce();
        awaitRebuild(i2.rebuilder);
        returned.countDown();
        cleaning.get(5, TimeUnit.SECONDS);
        sweeper.sweepOnce();

        assertThat(beats).containsExactly(HeartbeatResult.MISSING);
        assertThat(instanceScore(dead)).isEqualTo((double) (T + 31_000));
        assertThat(slices)
            .containsExactly(
                new DeadInstanceResult(DeadInstanceResult.Outcome.PARTIAL, 200),
                new DeadInstanceResult(DeadInstanceResult.Outcome.ALIVE, 0));
        assertThat(adds).filteredOn(a -> a.outcome() == AddResult.Outcome.ADDED).hasSize(200);
        assertThat(adds).filteredOn(a -> a.outcome() == AddResult.Outcome.EXISTS).hasSize(250);
        assertThat(redis.opsForSet().members(PresenceRedisKeys.instanceConns(dead)))
            .containsExactlyInAnyOrderElementsOf(localPairs);
      }
    }
  }

  @Nested
  @DisplayName("재구축")
  class Rebuild {

    @Test
    @DisplayName(
        "Redis를 통째로 비운 뒤 갱신하면 방 찾기가 방을 한 번 되살리고 로컬 표의 두 쌍을 더하며, 방장이 있어 유예가 없고 첫 발행 버전은 그때 시각이다")
    void rebuildsAfterFlush() {
      LocalTables.subscribe(registry, "c1", U1, R1);
      LocalTables.subscribe(registry, "c2", U2, R1);
      flushRedis();
      clearInvocations(roomAccess);
      long s = T + 7_000;
      clock.setMillis(s);

      heartbeat.beatOnce();
      awaitRebuild(rebuilder);
      assertThat(publisher.awaitIdle(Duration.ofSeconds(5))).isTrue();

      verify(roomAccess, times(1)).find(R1);
      assertThat(users(R1))
          .containsExactlyInAnyOrderEntriesOf(Map.of(U1.toString(), "1", U2.toString(), "1"));
      assertThat(hash(roomKey(R1, "host-grace"))).isEmpty();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      assertThat(events.ofType(ViewerCountPublisher.EVENT_TYPE))
          .extracting(Published::payload)
          .extracting(p -> ((ViewerCountPayload) p).memberVersion())
          .containsExactly(s);
    }

    @Test
    @DisplayName("재구축이 방의 쌍 목록을 읽은 뒤 한 연결이 끊기면 그 쌍의 추가 뒤 재확인이 빼 연결 수에 남지 않는다")
    void removesPairLeftDuringRebuild() throws Exception {
      LocalTables.subscribe(registry, "c1", U1, R1);
      LocalTables.subscribe(registry, "c2", U2, R1);
      CountDownLatch beforeAdd = new CountDownLatch(1);
      CountDownLatch left = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                beforeAdd.countDown();
                left.await(5, TimeUnit.SECONDS);
                return invocation.callRealMethod();
              })
          .when(repository)
          .add(eq(R1), eq("c2"), any(), anyBoolean(), anyString(), any());

      heartbeat.beatOnce();
      await(beforeAdd);
      LocalTables.disconnect(registry, "c2");
      presence.onDisconnected("c2", U2, Set.of(R1));
      left.countDown();
      awaitRebuild(rebuilder);

      assertThat(users(R1)).containsExactly(Map.entry(U1.toString(), "1"));
      assertThat(hash(roomKey(R1, "conns"))).doesNotContainKey("c2");
    }

    @Test
    @DisplayName("로컬 표에 끝난 방이 있으면 재구축은 그 방에 더하지 않는다")
    void skipsEndedRoom() {
      LocalTables.subscribe(registry, "c1", U1, R3);
      LocalTables.subscribe(registry, "c2", U2, R1);

      heartbeat.beatOnce();
      awaitRebuild(rebuilder);

      verify(repository, never()).add(eq(R3), anyString(), any(), anyBoolean(), anyString(), any());
      assertThat(users(R1)).containsExactly(Map.entry(U2.toString(), "1"));
    }

    @Test
    @DisplayName("방 찾기가 RDS 예외면 그 방만 건너뛰고, 다음 갱신(OK) 때 그 방만 다시 해 성공한다")
    void retriesFailedRoomOnNextBeat() {
      roomAccess.find(R2);
      LocalTables.subscribe(registry, "c1", U2, R1);
      LocalTables.subscribe(registry, "c4", U3, R2);
      doThrow(new DataAccessResourceFailureException("rds down"))
          .doCallRealMethod()
          .when(roomAccess)
          .find(R1);
      clearInvocations(roomAccess);

      heartbeat.beatOnce();
      awaitRebuild(rebuilder);
      assertThat(users(R1)).isEmpty();
      assertThat(users(R2)).containsExactly(Map.entry(U3.toString(), "1"));

      heartbeat.beatOnce();
      awaitRebuild(rebuilder);

      assertThat(users(R1)).containsExactly(Map.entry(U2.toString(), "1"));
      verify(roomAccess, times(2)).find(R1);
      verify(roomAccess, times(1)).find(R2);
    }
  }

  @Nested
  @DisplayName("스케줄")
  class Schedule {

    /** 시간을 줄인 설정 — 스윕 50ms, 갱신 100ms, 죽은 서버 기준 600ms, 재구축 기준 400ms. */
    private PresenceProperties scaled() {
      PresenceProperties base = properties();
      return new PresenceProperties(
          base.gracePeriod(),
          base.emptyPeriod(),
          new PresenceProperties.Sweep(Duration.ofMillis(50), base.sweep().batch()),
          base.retryDelay(),
          base.timerLockTtl(),
          new PresenceProperties.Heartbeat(
              Duration.ofMillis(100), Duration.ofMillis(600), Duration.ofMillis(400)),
          base.reserveDelay(),
          base.publish(),
          base.retry(),
          base.deadInstance(),
          new PresenceProperties.Scheduling(true),
          base.handover(),
          base.hostBroadcast());
    }

    @Test
    @DisplayName("처리기가 스윕 스레드를 붙잡고 있어도 생존 갱신은 제 간격으로 이어져 다른 서버가 그 서버를 정리하지 않는다")
    void heartbeatKeepsGoingWhileSweepIsStuck() throws Exception {
      Clock real = Clock.systemUTC();
      CountDownLatch inHandler = new CountDownLatch(1);
      CountDownLatch release = new CountDownLatch(1);
      HostDelegationHandler stuck =
          expiry -> {
            inHandler.countDown();
            try {
              release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            return DelegationOutcome.DELEGATED;
          };
      PresenceProperties scaled = scaled();
      try (PresenceBundle i1 =
              PresenceBundle.create(
                  context, scaled, repository, stuck, roomId -> EmptyRoomOutcome.RETRY, real);
          PresenceBundle i2 =
              PresenceBundle.create(
                  context,
                  scaled,
                  repository,
                  expiry -> DelegationOutcome.RETRY,
                  roomId -> EmptyRoomOutcome.RETRY,
                  real)) {
        repository.add(R1, "c2", U2, i1.instanceId(), real.instant());
        redis
            .opsForHash()
            .putAll(
                roomKey(R1, "host-grace"),
                Map.of("absentHost", U1.toString(), "hostVersion", "0", "held", "0"));
        redis
            .opsForZSet()
            .add(PresenceRedisKeys.TIMERS, TimerKind.GRACE.member(R1), real.millis() - 1);
        i1.heartbeat.beatOnce();
        i1.heartbeat.startSchedule();
        i1.sweeper.startSchedule();
        try {
          await(inHandler);
          List<Double> scores = new ArrayList<>();
          for (int i = 0; i < 8; i++) {
            TimeUnit.MILLISECONDS.sleep(150);
            scores.add(instanceScore(i1.instanceId()));
          }
          i2.sweeper.sweepOnce();

          assertThat(new HashSet<>(scores)).hasSizeGreaterThanOrEqualTo(6);
          assertThat(scores).isSorted();
          assertThat(instanceScore(i1.instanceId())).isNotNull();
          assertThat(hash(roomKey(R1, "conns"))).containsKey("c2");
        } finally {
          release.countDown();
          i1.sweeper.stopSchedule();
          i1.heartbeat.stopSchedule();
          i1.sweeper.awaitTickDone(Duration.ofSeconds(5));
        }
      }
    }
  }

  @Nested
  @DisplayName("종료")
  class Shutdown {

    @Test
    @DisplayName("접속 상태 수명 단계는 연결 나눠 닫기·서버 간 브리지 뒤, 웹 서버 정지 앞이다")
    void stopsBetweenBridgeAndWebServer() {
      assertThat(PresenceLifecycle.PHASE)
          .isLessThan(RealtimeLifecycle.DRAIN)
          .isLessThan(BRIDGE_PHASE)
          .isGreaterThan(WebServerApplicationContext.START_STOP_LIFECYCLE_PHASE);
      assertThat(context.getBean(PresenceLifecycle.class).getPhase())
          .isEqualTo(PresenceLifecycle.PHASE);
    }

    @Test
    @DisplayName(
        "멈추면 정지 표시 뒤 재구축의 추가·새 구독 훅의 Redis 호출이 없고, 자기 서버를 정지 시각으로 강제 정리해 남은 쌍·색인·생존 원소를 지운다")
    void cleansOwnInstanceOnStop() throws Exception {
      PresenceRedisRepository own = spy(new PresenceRedisRepository(redis, properties()));
      roomAccess.find(R2);
      CountDownLatch finding = new CountDownLatch(1);
      CountDownLatch found = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                finding.countDown();
                awaitUninterruptibly(found);
                return invocation.callRealMethod();
              })
          .when(roomAccess)
          .find(R2);
      // 발행 실행기가 같은 스파이를 쓰기 전에 걸어 둔다 — 다른 스레드가 부르는 도중에 걸면 스터빙이 깨진다.
      doThrow(new DataAccessResourceFailureException("redis down"))
          .when(own)
          .remove(eq(R1), eq("c5"), anyString(), any());
      try (PresenceBundle i1 = PresenceBundle.create(context, properties(), own)) {
        LocalTables.subscribe(i1.registry, "c5", U2, R1);
        i1.service.onRoomSubscribed("c5", U2, R1);
        LocalTables.release(i1.registry, "c5", R1);
        i1.service.onRoomReleased("c5", U2, R1);
        assertThat(i1.service.retryPending()).isEqualTo(1);
        assertThat(hash(roomKey(R1, "conns"))).containsKey("c5");
        LocalTables.subscribe(i1.registry, "c6", U3, R2);
        i1.heartbeat.beatOnce();
        await(finding);
        PresenceLifecycle lifecycle =
            new PresenceLifecycle(
                i1.service,
                i1.sweeper,
                i1.heartbeat,
                i1.rebuilder,
                i1.publisher,
                own,
                i1.registry,
                context.getBean(PresenceMetrics.class),
                properties(),
                clock);
        long stoppedAt = T + 5_000;
        clock.setMillis(stoppedAt);

        lifecycle.stop();
        LocalTables.subscribe(i1.registry, "c9", U3, R1);
        assertThatThrownBy(() -> i1.service.onRoomSubscribed("c9", U3, R1))
            .isInstanceOf(SessionLifecycleStoppedException.class);
        found.countDown();
        TimeUnit.MILLISECONDS.sleep(200);

        verify(own, never()).add(eq(R2), eq("c6"), any(), anyBoolean(), anyString(), any());
        verify(own, never()).add(eq(R1), eq("c9"), any(), anyBoolean(), anyString(), any());
        verify(own).cleanOwnInstance(i1.instanceId(), at(5_000));
        assertThat(hash(roomKey(R1, "conns"))).isEmpty();
        assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (stoppedAt + 60_000));
        assertThat(instanceScore(i1.instanceId())).isNull();
        assertThat(redis.hasKey(PresenceRedisKeys.instanceConns(i1.instanceId()))).isFalse();
      } finally {
        found.countDown();
      }
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
      boolean interrupted = false;
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (latch.getCount() > 0 && System.nanoTime() < deadline) {
        try {
          latch.await(50, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
          interrupted = true;
        }
      }
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  @Nested
  @DisplayName("명령 시간 제한")
  class CommandTimeout {

    @Test
    @DisplayName("Redis 명령 시간 제한은 500ms이고, Redis가 응답하지 않으면 구독 훅은 그 안팎(800ms 이하)에 데이터 접근 예외로 끝난다")
    void failsWithinCommandTimeout() {
      assertThat(
              context
                  .getBean(LettuceConnectionFactory.class)
                  .getClientConfiguration()
                  .getCommandTimeout())
          .isEqualTo(Duration.ofMillis(500));
      LocalTables.subscribe(registry, "c1", U2, R1);
      TestcontainersConfiguration.pauseRedis();
      long started = System.nanoTime();
      try {
        assertThatThrownBy(() -> presence.onRoomSubscribed("c1", U2, R1))
            .isInstanceOf(DataAccessException.class);
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertThat(elapsed).isBetween(400L, 800L);
      } finally {
        TestcontainersConfiguration.unpauseRedis();
      }
    }
  }
}
