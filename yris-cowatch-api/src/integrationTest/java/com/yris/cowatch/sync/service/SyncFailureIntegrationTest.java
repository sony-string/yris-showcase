package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.catalog.CatalogClient;
import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.syncstate.EpisodeChanged;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.sync.dto.interdomain.command.SyncOperationCommand;
import com.yris.cowatch.sync.service.SyncTestBeans.Fault;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 장애·모호한 결과·두 서버(SPEC §2 「모호한 결과」, §8). 표시 이름의 {@code #n}은 SPEC §4 케이스 번호다. */
class SyncFailureIntegrationTest extends SyncIntegrationTestSupport {

  @Autowired SyncCommandService commands;
  @Autowired SyncScriptRunner scripts;
  @Autowired SyncInitializer initializer;
  @Autowired SyncBroadcaster broadcaster;
  @Autowired CatalogClient catalogClient;
  @Autowired SyncMetrics metrics;

  static void assertNoErrors(Client client) throws InterruptedException {
    Thread.sleep(QUIET.toMillis());
    assertThat(client.errors).as("오류 프레임").isEmpty();
  }

  @Test
  @DisplayName("#38 두 서버에서 pause(seq 11)·seek(seq 12) 동시 — 받아들인 것마다 방송 1회, 마지막 상태는 seq 12")
  void twoServersConcurrently() throws Exception {
    r1Playing4131();
    SyncCommandService other =
        new SyncCommandService(
            rooms, repository, scripts, initializer, broadcaster, catalogClient, metrics);
    CountDownLatch start = new CountDownLatch(1);
    SyncOperationCommand pause =
        new SyncOperationCommand(
            R1, U1, 11, 0, 4131, OttProvider.NETFLIX, "81004131", 724_000, "PAUSED", "pause", null);
    SyncOperationCommand seek =
        new SyncOperationCommand(
            R1, U1, 12, 0, 4131, OttProvider.NETFLIX, "81004131", 870_000, "PLAYING", "seek", null);
    double stale = counter("yris.sync.rejected", "reason", "stale");

    Thread first = Thread.ofPlatform().start(() -> runAfter(start, () -> commands.report(pause)));
    Thread second = Thread.ofPlatform().start(() -> runAfter(start, () -> other.report(seek)));
    start.countDown();
    first.join(5_000);
    second.join(5_000);

    List<SyncWireState> sent = bus.sync(R1);
    boolean pauseDropped = counter("yris.sync.rejected", "reason", "stale") == stale + 1;
    assertThat(sent).hasSize(pauseDropped ? 1 : 2);
    assertThat(sent).extracting(SyncWireState::syncVersion).doesNotHaveDuplicates();
    SyncWireState later =
        sent.stream().max(Comparator.comparingLong(SyncWireState::syncVersion)).orElseThrow();
    assertThat(later.reportSeq()).isEqualTo(12);
    assertThat(state(R1))
        .containsEntry("reportSeq", "12")
        .containsEntry("positionMs", "870000")
        .containsEntry("syncVersion", Long.toString(later.syncVersion()));
  }

  @Test
  @DisplayName(
      "#91 Redis가 멈춘 중 pause — isHost의 명령 제한(500ms)에 걸려 1.5초 안에 버림, 방송 0, 오류 프레임 0, WARN sync.unavailable")
  void redisPausedReport() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    long elapsed;
    try (CapturedLogs logs = CapturedLogs.root()) {
      TestcontainersConfiguration.pauseRedis();
      try {
        long started = System.nanoTime();
        u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
        awaitUntil(
            Duration.ofSeconds(5), () -> !SyncInitIntegrationTest.syncLogs(logs, "WARN").isEmpty());
        elapsed = (System.nanoTime() - started) / 1_000_000;
      } finally {
        TestcontainersConfiguration.unpauseRedis();
      }

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "WARN"))
          .extracting(CapturedLogs.Event::message)
          .containsExactly("sync.unavailable");
    }
    assertThat(elapsed).isLessThan(1_500);
    assertThat(bus.sync(R1)).isEmpty();
    assertNoErrors(u1);
  }

  @Test
  @DisplayName(
      "#92 실행 뒤 시간 초과 — 다시 읽은 (0, 11)이면 방송 1회(pause), 오류 프레임 0, WARN script-timeout-applied")
  void timeoutAfterApplied() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    repository.inject(Fault.TIMEOUT_AFTER);

    try (CapturedLogs logs = CapturedLogs.root()) {
      u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
      awaitUntil(Duration.ofSeconds(5), () -> bus.sync(R1).size() == 1);

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "WARN"))
          .extracting(CapturedLogs.Event::message)
          .containsExactly("sync.script-timeout-applied");
    }
    assertThat(bus.sync(R1).getFirst().cause()).isEqualTo("pause");
    assertThat(state(R1)).containsEntry("reportSeq", "11").containsEntry("status", "PAUSED");
    assertNoErrors(u1);
  }

  @Test
  @DisplayName(
      "#92 (리뷰 회귀) 저장만 할 tick(마지막 방송 N − 1,000)이 실행 뒤 시간 초과 — 다시 읽어도 저장만: 방송 0, op{tick, stored} +1")
  void storedTickTimeoutAfterApplied() throws Exception {
    r1Playing4131();
    hset(R1, "lastBroadcastAt", Long.toString(now() - 1_000));
    repository.inject(Fault.TIMEOUT_AFTER);
    double stored = counter("yris.sync.op", "type", "tick", "result", "stored");

    try (CapturedLogs logs = CapturedLogs.root()) {
      commands.report(tick(11));

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "WARN"))
          .extracting(CapturedLogs.Event::message)
          .containsExactly("sync.script-timeout-applied");
    }
    assertThat(state(R1)).containsEntry("reportSeq", "11").containsEntry("positionMs", "750000");
    assertThat(bus.sync(R1)).isEmpty();
    assertThat(counter("yris.sync.op", "type", "tick", "result", "stored")).isEqualTo(stored + 1);
  }

  @Test
  @DisplayName(
      "#92 (리뷰 회귀) n을 바꾼 tick(보고 전 n 30000 → 5000)이 실행 뒤 시간 초과 — 다시 읽어도 방송 1회(cause interval, reportIntervalMs 5000)")
  void intervalTickTimeoutAfterApplied() throws Exception {
    r1Playing4131();
    hset(R1, "reportIntervalMs", "30000", "lastBroadcastAt", Long.toString(now() - 1_000));
    repository.inject(Fault.TIMEOUT_AFTER);

    commands.report(tick(11));

    assertThat(bus.sync(R1))
        .singleElement()
        .satisfies(
            s -> {
              assertThat(s.cause()).isEqualTo("interval");
              assertThat(s.reportIntervalMs()).isEqualTo(5_000);
              assertThat(s.reportSeq()).isEqualTo(11);
            });
  }

  /** U1 {@code tick}(그 순번, PLAYING, 750,000) — R1 4131. */
  static SyncOperationCommand tick(long seq) {
    return new SyncOperationCommand(
        R1, U1, seq, 0, 4131, OttProvider.NETFLIX, "81004131", 750_000, "PLAYING", "tick", null);
  }

  @Test
  @DisplayName("#93 실행 전 시간 초과 — 버림, 상태 그대로, 방송 0, 오류 프레임 0")
  void timeoutBeforeExecution() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    repository.inject(Fault.TIMEOUT_BEFORE);
    double unavailable = counter("yris.sync.op", "type", "pause", "result", "unavailable");

    u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
    awaitUntil(
        Duration.ofSeconds(5),
        () -> counter("yris.sync.op", "type", "pause", "result", "unavailable") > unavailable);

    assertThat(field(R1, "status")).isEqualTo("PLAYING");
    assertThat(field(R1, "reportSeq")).isEqualTo("10");
    assertThat(bus.sync(R1)).isEmpty();
    assertNoErrors(u1);
  }

  @Test
  @DisplayName("#94 회차 보고가 실행 뒤 시간 초과 — 방송 1회, 완료(4131)·변경(4132) 각 1건")
  void episodeTimeoutAfterApplied() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    repository.inject(Fault.TIMEOUT_AFTER);

    u1.send(R1, report("episode", 11, 0, "PLAYING", 3_000, 4131, "81004132"));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(R1).size() >= 2);
    Thread.sleep(QUIET.toMillis());

    assertThat(bus.sync(R1)).singleElement().extracting(SyncWireState::cause).isEqualTo("episode");
    assertThat(events.events(R1))
        .extracting(e -> e.getClass().getSimpleName())
        .containsExactly("EpisodeCompleted", "EpisodeChanged");
    assertThat(((EpisodeCompleted) events.events(R1).get(0)).episode())
        .isEqualTo(new EpisodeRef(4131, 2, 5));
    assertThat(((EpisodeChanged) events.events(R1).get(1)).episode())
        .isEqualTo(new EpisodeRef(4132, 2, 6));
  }

  @Test
  @DisplayName("#97 스크립트 오류(예상 못 한 예외) — 버림, 오류 프레임 0, ERROR sync.error 1줄")
  void scriptError() throws Exception {
    r1Playing4131();
    Client u1 = connect(U1, R1);
    repository.inject(Fault.SCRIPT_ERROR);

    try (CapturedLogs logs = CapturedLogs.root()) {
      u1.send(R1, report("pause", 11, "PAUSED", 724_000, 4131));
      awaitUntil(
          Duration.ofSeconds(5), () -> !SyncInitIntegrationTest.syncLogs(logs, "ERROR").isEmpty());

      assertThat(SyncInitIntegrationTest.syncLogs(logs, "ERROR"))
          .extracting(CapturedLogs.Event::message)
          .containsExactly("sync.error");
    }
    assertThat(bus.sync(R1)).isEmpty();
    assertNoErrors(u1);
  }

  @Test
  @DisplayName(
      "#114 종료 회차 완료가 실행 뒤 시간 초과 — 다시 읽은 reportSeq 11·completed 1이면 방송 1회, EpisodeCompleted(4138) 1건, 방이 닫힌다")
  void completionTimeoutAfterApplied() throws Exception {
    ensureState(R1, U2);
    onEpisode(R1, 4138);
    playing(R1, 0, now() - 3_000);
    reportState(R1);
    Client u1 = connect(U1, R1);
    repository.inject(Fault.TIMEOUT_AFTER);

    u1.send(R1, report("tick", 11, "PLAYING", 1_560_000, 4138));
    awaitUntil(Duration.ofSeconds(5), () -> !events.events(R1).isEmpty());
    Thread.sleep(QUIET.toMillis());

    assertThat(bus.sync(R1)).singleElement().satisfies(s -> assertThat(s.completed()).isTrue());
    assertThat(events.events(R1))
        .singleElement()
        .isInstanceOfSatisfying(
            EpisodeCompleted.class,
            c -> assertThat(c.episode()).isEqualTo(new EpisodeRef(4138, 2, 12)));
    awaitUntil(Duration.ofSeconds(10), () -> syncKeys(R1) == 0);
  }

  static void runAfter(CountDownLatch start, Runnable action) {
    try {
      start.await(5, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return;
    }
    action.run();
  }
}
