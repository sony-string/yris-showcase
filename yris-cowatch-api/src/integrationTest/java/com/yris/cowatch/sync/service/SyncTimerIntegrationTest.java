package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.sync.repository.SyncRedisKeys;
import com.yris.cowatch.sync.repository.SyncTimerKind;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 침묵 스윕·방장 교체·방 끝(SPEC §2 「침묵 마감」·「방장 교체」·「방 끝」, §5.5). 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다. */
class SyncTimerIntegrationTest extends SyncIntegrationTestSupport {

  @Autowired SyncScriptRunner scripts;
  @Autowired SyncInitializer initializer;
  @Autowired SyncBroadcaster broadcaster;
  @Autowired SyncMetrics metrics;
  @Autowired SyncProperties properties;
  @Autowired SyncLifecycleListener listener;
  @Autowired RoomLifecycle lifecycle;

  /** 방 끝 실행기를 막고 대기열을 채울 때 쓰는 다른 방. */
  static final String OTHER_ROOM_A = "r_00000000000070008000000000000901";

  static final String OTHER_ROOM_B = "r_00000000000070008000000000000902";

  /** 같은 Redis를 쓰는 다른 서버의 스윕. */
  SyncTimerSweeper otherServer(boolean scheduling) {
    SyncProperties props =
        new SyncProperties(
            properties.interval(),
            properties.silence(),
            properties.load(),
            properties.hostGrace(),
            properties.sweep(),
            properties.retryDelay(),
            properties.hostChanged(),
            new SyncProperties.Scheduling(scheduling));
    return new SyncTimerSweeper(
        repository, scripts, initializer, broadcaster, load, metrics, props);
  }

  /** R1 4131 재생 중·기본 보고 상태이고 침묵 마감이 지났다. */
  long silenceDue() throws Exception {
    r1Playing4131();
    long due = now() - 10;
    schedule(R1, SyncTimerKind.SILENCE, due);
    return due;
  }

  @Test
  @DisplayName(
      "#132 침묵 마감 — 신호 0·버전 오름·재생 상태·changeVersion 그대로·방송 1회, 침묵 M + 60,000, 다시 오면 SKIPPED")
  void silenceFires() throws Exception {
    silenceDue();
    Map<Object, Object> before = state(R1);

    sweeper.sweepOnce();

    Map<Object, Object> after = state(R1);
    long m = Long.parseLong(after.get("lastBroadcastAt").toString());
    assertThat(after)
        .containsEntry("hostReporting", "0")
        .containsEntry("status", before.get("status"))
        .containsEntry("episode", before.get("episode"))
        .containsEntry("positionMs", before.get("positionMs"))
        .containsEntry("changeVersion", before.get("changeVersion"));
    assertThat(Long.parseLong(after.get("syncVersion").toString()))
        .isGreaterThan(Long.parseLong(before.get("syncVersion").toString()));
    assertThat(broadcasts(R1, "silence"))
        .singleElement()
        .satisfies(s -> assertThat(s.hostReporting()).isFalse());
    assertThat(silence(R1)).isEqualTo(m + 60_000);

    long version = Long.parseLong(after.get("syncVersion").toString());
    long again = now() - 10;
    schedule(R1, SyncTimerKind.SILENCE, again);
    sweeper.sweepOnce();

    assertThat(bus.sync(R1)).hasSize(1);
    assertThat(field(R1, "syncVersion")).isEqualTo(Long.toString(version));
    assertThat(silence(R1)).isGreaterThan(again + 50_000);
  }

  @Test
  @DisplayName(
      "#132 (리뷰 회귀) 침묵 처리가 실행 뒤 시간 초과 — 다시 읽은 신호 0·예약 점수 바뀜이면 방송 1회(silence), WARN script-timeout-applied")
  void silenceTimeoutAfterApplied() throws Exception {
    long due = silenceDue();
    repository.inject(SyncTestBeans.Fault.TIMEOUT_AFTER);
    double ok = counter("yris.sync.timer", "type", "silence", "result", "ok");

    try (CapturedLogs logs = CapturedLogs.root()) {
      sweeper.sweepOnce();

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "WARN"))
          .extracting(CapturedLogs.Event::message)
          .containsExactly("sync.script-timeout-applied");
    }
    assertThat(field(R1, "hostReporting")).isEqualTo("0");
    assertThat(broadcasts(R1, "silence"))
        .singleElement()
        .satisfies(s -> assertThat(s.hostReporting()).isFalse());
    assertThat(counter("yris.sync.timer", "type", "silence", "result", "ok")).isEqualTo(ok + 1);
    assertThat(silence(R1))
        .isNotEqualTo(due)
        .isEqualTo(Long.parseLong(field(R1, "lastBroadcastAt")) + 60_000);
  }

  @Test
  @DisplayName(
      "#132 (리뷰 회귀) 이미 신호 0이라 건너뛴 침묵이 실행 뒤 시간 초과면 방송 0(예약만 다시 잡힘) / 실행 전 시간 초과면 원소 그대로, 다음 틱이 방송 1회")
  void silenceTimeoutSkippedOrNotApplied() throws Exception {
    silenceDue();
    hset(R1, "hostReporting", "0");
    repository.inject(SyncTestBeans.Fault.TIMEOUT_AFTER);

    sweeper.sweepOnce();

    assertThat(bus.sync(R1)).isEmpty();
    assertThat(silence(R1)).isGreaterThan(now() + 50_000);

    hset(R1, "hostReporting", "1");
    long due = now() - 10;
    schedule(R1, SyncTimerKind.SILENCE, due);
    repository.inject(SyncTestBeans.Fault.TIMEOUT_BEFORE);

    sweeper.sweepOnce();

    assertThat(bus.sync(R1)).isEmpty();
    assertThat(silence(R1)).isEqualTo(due);

    sweeper.sweepOnce();

    assertThat(broadcasts(R1, "silence")).hasSize(1);
  }

  @Test
  @DisplayName("#56 방장 바뀜 — 교체 스레드에서 신호 0·보고 버전 1·순번 없음·횟수 3·n 2000, 침묵 M + 60,000, 방송 1회")
  void hostChanged() throws Exception {
    r1Playing4131();
    hset(R1, "reportSeq", "412");
    Map<Object, Object> before = state(R1);

    try (CapturedLogs logs = CapturedLogs.root()) {
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
      awaitUntil(Duration.ofSeconds(5), () -> !broadcasts(R1, "host-changed").isEmpty());

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "INFO"))
          .filteredOn(e -> e.message().equals("sync.change"))
          .singleElement()
          .extracting(CapturedLogs.Event::threadName)
          .isEqualTo(SyncLifecycleListener.THREAD_NAME);
    }
    Map<Object, Object> after = state(R1);
    long m = Long.parseLong(after.get("lastBroadcastAt").toString());
    assertThat(after)
        .containsEntry("hostReporting", "0")
        .containsEntry("reportHostVersion", "1")
        .containsEntry("fastReportsLeft", "3")
        .containsEntry("reportIntervalMs", "2000")
        .containsEntry("changeVersion", before.get("changeVersion"))
        .containsEntry("positionMs", before.get("positionMs"))
        .containsEntry("referenceAt", before.get("referenceAt"))
        .doesNotContainKey("reportSeq");
    assertThat(silence(R1)).isEqualTo(m + 60_000);
    assertThat(broadcasts(R1, "host-changed"))
        .singleElement()
        .satisfies(
            s -> {
              assertThat(s.hostReporting()).isFalse();
              assertThat(s.reportSeq()).isNull();
              assertThat(s.reportIntervalMs()).isEqualTo(2_000);
            });
  }

  @Test
  @DisplayName(
      "#60 Redis가 멈춰도 방장 교체 사건은 발행 스레드를 50ms 안에 돌려주고, 처리는 sync-host-changed 스레드에서 WARN 1줄·다시 시도 0")
  void hostChangedDoesNotBlockPublisher() throws Exception {
    ensureState(R1, U2);
    HostChanged changed = new HostChanged(R1, U2, 1, "GRACE_EXPIRED", Instant.now());
    try (CapturedLogs logs = CapturedLogs.root()) {
      TestcontainersConfiguration.pauseRedis();
      long elapsed;
      try {
        long started = System.nanoTime();
        listener.onHostChanged(changed);
        elapsed = (System.nanoTime() - started) / 1_000_000;
        awaitUntil(
            Duration.ofSeconds(5), () -> !SyncInitIntegrationTest.syncLogs(logs, "WARN").isEmpty());
      } finally {
        TestcontainersConfiguration.unpauseRedis();
      }

      assertThat(elapsed).isLessThan(50);
      assertThat(SyncInitIntegrationTest.syncLogs(logs, "WARN"))
          .singleElement()
          .satisfies(
              e -> {
                assertThat(e.message()).isEqualTo("sync.unavailable");
                assertThat(e.threadName()).isEqualTo(SyncLifecycleListener.THREAD_NAME);
              });
    }
    assertThat(repository.opCalls("host-changed")).isEqualTo(1);
  }

  @Test
  @DisplayName("#77 두 서버가 같은 침묵 예약을 읽고 동시에 풀면 한쪽 OK·다른 쪽 GONE — 방송 1회(silence)")
  void twoServersSameSilence() throws Exception {
    silenceDue();
    CountDownLatch arrived = new CountDownLatch(2);
    CountDownLatch release = new CountDownLatch(1);
    repository.beforeOp(
        args -> {
          if (args.kind().equals("silence")) {
            arrived.countDown();
            await(release);
          }
        });
    SyncTimerSweeper other = otherServer(false);
    double gone = counter("yris.sync.timer", "type", "silence", "result", "gone");

    Thread first = Thread.ofPlatform().start(sweeper::sweepOnce);
    Thread second = Thread.ofPlatform().start(other::sweepOnce);
    assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
    release.countDown();
    first.join(5_000);
    second.join(5_000);

    assertThat(broadcasts(R1, "silence")).hasSize(1);
    assertThat(counter("yris.sync.timer", "type", "silence", "result", "gone")).isEqualTo(gone + 1);
  }

  @Test
  @DisplayName("#78 스윕이 침묵 예약을 읽고 멈춘 사이 U1 tick이 받아들여지면 스윕은 GONE, hostReporting 1 그대로, 방송은 보고의 1회뿐")
  void sweepRacesReport() throws Exception {
    silenceDue();
    Client u1 = connect(U1, R1);
    CountDownLatch arrived = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    Thread sweep = Thread.ofPlatform().unstarted(sweeper::sweepOnce);
    repository.beforeOp(
        args -> {
          if (Thread.currentThread() == sweep) {
            arrived.countDown();
            await(release);
          }
        });

    sweep.start();
    assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
    u1.send(R1, report("tick", 11, "PLAYING", 750_000, 4131));
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(R1).size() == 1);
    release.countDown();
    sweep.join(5_000);

    assertThat(field(R1, "hostReporting")).isEqualTo("1");
    assertThat(bus.sync(R1)).singleElement().extracting(SyncWireState::cause).isEqualTo("tick");
  }

  @Test
  @DisplayName("#79 서버 1이 침묵 원소를 읽고 처리 전에 멈추면 원소는 그대로이고 서버 2의 다음 틱이 처리한다")
  void serverStopsBeforeProcessing() throws Exception {
    long due = silenceDue();

    assertThat(repository.due(100, 60_000).timers()).isNotEmpty();
    assertThat(silence(R1)).isEqualTo(due);
    otherServer(false).sweepOnce();

    assertThat(field(R1, "hostReporting")).isEqualTo("0");
    assertThat(broadcasts(R1, "silence")).hasSize(1);
  }

  @Test
  @DisplayName("#80 때가 된 침묵 150개(방 150) — 첫 틱 100개·둘째 틱 50개, 처리 순서는 점수 순과 다르다")
  void batches() throws Exception {
    long n = now();
    List<String> byScore = new ArrayList<>();
    for (int i = 0; i < 150; i++) {
      String roomId = "r_%032x".formatted(0xabc000L + i);
      byScore.add(roomId);
      schedule(roomId, SyncTimerKind.SILENCE, n - 10_000 + i);
    }

    sweeper.sweepOnce();

    assertThat(redis.opsForZSet().size(SyncRedisKeys.TIMERS)).isEqualTo(50);
    assertThat(rooms.findOrder)
        .hasSize(100)
        .containsExactlyInAnyOrderElementsOf(byScore.subList(0, 100));
    assertThat(rooms.findOrder).isNotEqualTo(byScore.subList(0, 100));
    assertThat(redis.opsForZSet().range(SyncRedisKeys.TIMERS, 0, -1))
        .containsExactlyInAnyOrderElementsOf(
            byScore.subList(100, 150).stream().map(SyncTimerKind.SILENCE::member).toList());

    sweeper.sweepOnce();

    assertThat(redis.opsForZSet().size(SyncRedisKeys.TIMERS)).isZero();
  }

  @Test
  @DisplayName("#81 틱 도중 Redis가 멈추면 그 틱은 끝나고 원소는 그대로, 회복 뒤 처리된다")
  void redisOutageDuringTick() throws Exception {
    long due = silenceDue();

    TestcontainersConfiguration.pauseRedis();
    try {
      assertThatCode(sweeper::sweepOnce).doesNotThrowAnyException();
    } finally {
      TestcontainersConfiguration.unpauseRedis();
    }

    assertThat(silence(R1)).isEqualTo(due);
    assertThat(bus.sync(R1)).isEmpty();
    sweeper.sweepOnce();
    assertThat(broadcasts(R1, "silence")).hasSize(1);
  }

  @Test
  @DisplayName(
      "#86 놓친 방 끝 — A 상태 없음·방 찾기 ENDED면 침묵 처리가 RESTORE_NEEDED → 방 찾기 → 정리, B 상태·예약 없음, 방송 0")
  void silenceCleansEndedRoom() throws Exception {
    silenceDue();
    findAnswersEnded(R1);
    dropRoomInfo(R1);

    sweeper.sweepOnce();

    assertThat(syncKeys(R1)).isZero();
    assertThat(bus.sync(R1)).isEmpty();
  }

  @Test
  @DisplayName("#87 A 상태만 없고 hostReporting 1이면 방 찾기 1회로 되살린 뒤 다시 실행해 방송 1회(silence)")
  void silenceRestores() throws Exception {
    silenceDue();
    dropRoomInfo(R1);
    rooms.reset();

    sweeper.sweepOnce();

    assertThat(rooms.finds.get()).isEqualTo(1);
    assertThat(broadcasts(R1, "silence")).hasSize(1);
  }

  @Test
  @DisplayName(
      "#88 방 끝 사건은 sync-host-changed에서 상태·R1:silence·옛 R1:resend를 지우고, 한 번 더 받아도 같은 결과·예외 0")
  void roomEnded() throws Exception {
    ensureState(R1, U2);
    redis.opsForZSet().add(SyncRedisKeys.TIMERS, R1 + ":resend", now() + 60_000);
    double ok = counter("yris.sync.event", "type", "room-ended", "result", "ok");

    publisher.publishEvent(new RoomEnded(R1, "EMPTY_TIMEOUT", Instant.now()));
    awaitUntil(Duration.ofSeconds(5), () -> syncKeys(R1) == 0);
    assertThatCode(() -> publisher.publishEvent(new RoomEnded(R1, "EMPTY_TIMEOUT", Instant.now())))
        .doesNotThrowAnyException();
    awaitUntil(
        Duration.ofSeconds(5),
        () -> counter("yris.sync.event", "type", "room-ended", "result", "ok") >= ok + 2);

    assertThat(syncKeys(R1)).isZero();
    assertThat(redis.opsForZSet().score(SyncRedisKeys.TIMERS, R1 + ":resend")).isNull();
    assertThat(repository.cleanupThreads())
        .hasSize(2)
        .containsOnly(SyncLifecycleListener.THREAD_NAME);
  }

  @Test
  @DisplayName("#90 스윕이 침묵 예약을 읽고 멈춘 사이 방이 끝나면 GONE, B 키 0")
  void lateSweepAfterEnd() throws Exception {
    silenceDue();
    CountDownLatch arrived = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    repository.beforeOp(
        args -> {
          if (args.kind().equals("silence")) {
            arrived.countDown();
            await(release);
          }
        });
    double gone = counter("yris.sync.timer", "type", "silence", "result", "gone");

    Thread sweep = Thread.ofPlatform().start(sweeper::sweepOnce);
    assertThat(arrived.await(5, TimeUnit.SECONDS)).isTrue();
    publisher.publishEvent(new RoomEnded(R1, "EMPTY_TIMEOUT", Instant.now()));
    awaitUntil(Duration.ofSeconds(5), () -> syncKeys(R1) == 0);
    release.countDown();
    sweep.join(5_000);

    assertThat(syncKeys(R1)).isZero();
    assertThat(bus.sync(R1)).isEmpty();
    assertThat(counter("yris.sync.timer", "type", "silence", "result", "gone")).isEqualTo(gone + 1);
  }

  @Test
  @DisplayName("#118 방 끝 실행기 — Redis가 멈춰도 sync 리스너는 50ms 안에 돌아오고 처리는 sync-host-changed에서 WARN 1줄")
  void roomEndedDoesNotBlockPublisher() throws Exception {
    ensureState(R1, U2);
    try (CapturedLogs logs = CapturedLogs.root()) {
      TestcontainersConfiguration.pauseRedis();
      long elapsed;
      try {
        long started = System.nanoTime();
        listener.onRoomEnded(new RoomEnded(R1, "EMPTY_TIMEOUT", Instant.now()));
        elapsed = (System.nanoTime() - started) / 1_000_000;
        awaitUntil(
            Duration.ofSeconds(5), () -> !SyncInitIntegrationTest.syncLogs(logs, "WARN").isEmpty());
      } finally {
        TestcontainersConfiguration.unpauseRedis();
      }

      assertThat(elapsed).isLessThan(50);
      assertThat(SyncInitIntegrationTest.syncLogs(logs, "WARN"))
          .singleElement()
          .satisfies(
              e -> {
                assertThat(e.message()).isEqualTo("sync.unavailable");
                assertThat(e.threadName()).isEqualTo(SyncLifecycleListener.THREAD_NAME);
              });
    }
  }

  @Test
  @DisplayName(
      "#118 방 끝 실행기 대기열이 가득이면 버리고 WARN sync.room-ended.rejected·event{room-ended, rejected} +1, 이어 침묵 처리가 정리해 B 키 0")
  void roomEndedQueueFull() throws Exception {
    ensureState(R1, U2);
    SyncProperties props =
        new SyncProperties(
            properties.interval(),
            properties.silence(),
            properties.load(),
            properties.hostGrace(),
            properties.sweep(),
            properties.retryDelay(),
            new SyncProperties.HostChanged(1),
            properties.scheduling());
    SyncLifecycleListener small =
        new SyncLifecycleListener(initializer, repository, scripts, broadcaster, metrics, props);
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    repository.onNextCleanup(
        () -> {
          entered.countDown();
          await(release);
        });
    double rejected = counter("yris.sync.event", "type", "room-ended", "result", "rejected");
    small.start();
    try {
      small.onRoomEnded(new RoomEnded(OTHER_ROOM_A, "EMPTY_TIMEOUT", Instant.now()));
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      small.onRoomEnded(new RoomEnded(OTHER_ROOM_B, "EMPTY_TIMEOUT", Instant.now()));

      try (CapturedLogs logs = CapturedLogs.root()) {
        small.onRoomEnded(new RoomEnded(R1, "EMPTY_TIMEOUT", Instant.now()));

        assertThat(SyncInitIntegrationTest.syncLogs(logs, "WARN"))
            .singleElement()
            .satisfies(e -> assertThat(e.message()).isEqualTo("sync.room-ended.rejected"));
      }
      assertThat(counter("yris.sync.event", "type", "room-ended", "result", "rejected"))
          .isEqualTo(rejected + 1);
      assertThat(syncKeys(R1)).isPositive();
    } finally {
      release.countDown();
      small.stop();
    }

    findAnswersEnded(R1);
    dropRoomInfo(R1);
    schedule(R1, SyncTimerKind.SILENCE, now() - 10);
    sweeper.sweepOnce();

    assertThat(syncKeys(R1)).isZero();
    assertThat(bus.sync(R1)).isEmpty();
  }

  @Test
  @DisplayName(
      "#147 옛 예약 멤버 — 지난 resend·autoplay는 지우고 silence는 처리, runtime(N + 600,000)은 때가 되면 지운다")
  void legacyMembers() throws Exception {
    silenceDue();
    String r2 = StubFixtures.R2;
    String r3 = StubFixtures.R3;
    long n = now();
    redis.opsForZSet().add(SyncRedisKeys.TIMERS, R1 + ":resend", n - 30);
    redis.opsForZSet().add(SyncRedisKeys.TIMERS, r2 + ":autoplay", n - 20);
    redis.opsForZSet().add(SyncRedisKeys.TIMERS, r3 + ":runtime", n + 600_000);
    double legacy = counter("yris.sync.timer", "type", "legacy", "result", "cleaned");

    try (CapturedLogs logs = CapturedLogs.root()) {
      sweeper.sweepOnce();

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "INFO"))
          .filteredOn(e -> e.message().equals("sync.timer.legacy-removed"))
          .singleElement()
          .satisfies(e -> assertThat(e.keyValues()).containsEntry("count", 2));
    }
    // 옛 멤버만 있던 R2는 지울 때 침묵 예약이 생긴다(끝난 방 정리를 맡길 예약, 리뷰 회귀)
    assertThat(redis.opsForZSet().range(SyncRedisKeys.TIMERS, 0, -1))
        .containsExactlyInAnyOrder(
            SyncTimerKind.SILENCE.member(R1), SyncTimerKind.SILENCE.member(r2), r3 + ":runtime");
    assertThat(silence(r2)).isBetween(n + 60_000, now() + 60_000);
    assertThat(field(R1, "hostReporting")).isEqualTo("0");
    assertThat(redis.hasKey(SyncRedisKeys.state(r2))).isFalse();
    assertThat(redis.hasKey(SyncRedisKeys.state(r3))).isFalse();
    assertThat(counter("yris.sync.timer", "type", "legacy", "result", "cleaned"))
        .isEqualTo(legacy + 2);

    redis.opsForZSet().add(SyncRedisKeys.TIMERS, r3 + ":runtime", now() - 10);
    sweeper.sweepOnce();

    assertThat(redis.opsForZSet().score(SyncRedisKeys.TIMERS, r3 + ":runtime")).isNull();
    assertThat(silence(r3)).isNotNull();
  }

  @Test
  @DisplayName(
      "#147 (리뷰 회귀) 옛 초기화 모양 — R1:resend만 있는 방은 지울 때 R1:silence = M + 60,000을 넣고, 방이 끝나면 그 예약이 B 키를 지운다")
  void legacyOnlyRoomKeepsCleanupTimer() throws Exception {
    ensureState(R1, U2);
    // 배포 전 sync-init 모양 — 새 칸 없이 autoPlayArmed가 있고, 예약은 R1:resend 하나
    hdel(R1, "changeVersion", "reportIntervalMs", "hostReporting");
    hset(R1, "autoPlayArmed", "0");
    redis.opsForZSet().remove(SyncRedisKeys.TIMERS, SyncTimerKind.SILENCE.member(R1));
    long n = now();
    redis.opsForZSet().add(SyncRedisKeys.TIMERS, R1 + ":resend", n - 10);
    Map<Object, Object> before = state(R1);

    sweeper.sweepOnce();

    assertThat(redis.opsForZSet().range(SyncRedisKeys.TIMERS, 0, -1))
        .containsExactly(SyncTimerKind.SILENCE.member(R1));
    assertThat(silence(R1)).isBetween(n + 60_000, now() + 60_000);
    assertThat(state(R1)).isEqualTo(before);
    assertThat(bus.sync(R1)).isEmpty();

    findAnswersEnded(R1);
    dropRoomInfo(R1);
    schedule(R1, SyncTimerKind.SILENCE, now() - 10);
    sweeper.sweepOnce();

    assertThat(syncKeys(R1)).isZero();
    assertThat(bus.sync(R1)).isEmpty();
  }

  @Test
  @DisplayName("#105 침묵 처리와 부하 표본은 sync-sweep, 방장 교체·방 끝은 sync-host-changed 스레드에서 한다")
  void threads() throws Exception {
    silenceDue();
    SyncTimerSweeper scheduled = otherServer(true);
    queue.readThreads.clear();

    scheduled.start();
    try {
      awaitUntil(Duration.ofSeconds(5), () -> "0".equals(field(R1, "hostReporting")));
    } finally {
      scheduled.stop();
    }
    assertThat(queue.readThreads).contains(SyncTimerSweeper.THREAD_NAME);

    try (CapturedLogs logs = CapturedLogs.root()) {
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
      awaitUntil(Duration.ofSeconds(5), () -> !broadcasts(R1, "host-changed").isEmpty());

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "INFO"))
          .filteredOn(e -> e.message().equals("sync.change"))
          .extracting(CapturedLogs.Event::threadName)
          .containsOnly(SyncLifecycleListener.THREAD_NAME);
    }
    publisher.publishEvent(new RoomEnded(R1, "RESET", Instant.now()));
    awaitUntil(Duration.ofSeconds(5), () -> syncKeys(R1) == 0);
    assertThat(repository.cleanupThreads()).containsExactly(SyncLifecycleListener.THREAD_NAME);
  }

  static void await(CountDownLatch latch) {
    try {
      latch.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
