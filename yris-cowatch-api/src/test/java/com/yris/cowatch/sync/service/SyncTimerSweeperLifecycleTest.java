package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yris.cowatch.sync.repository.DueTimers;
import com.yris.cowatch.sync.repository.SyncRedisRepository;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 스윕 스레드·수명(SPEC §4 #82, §3.6) — 컨텍스트 없이 소유 빈의 시작·정지를 본다. */
class SyncTimerSweeperLifecycleTest {

  static SyncProperties properties(boolean scheduling) {
    SyncProperties base = SyncLoadMonitorTest.properties();
    return new SyncProperties(
        base.interval(),
        base.silence(),
        base.load(),
        base.hostGrace(),
        base.sweep(),
        base.retryDelay(),
        base.hostChanged(),
        new SyncProperties.Scheduling(scheduling));
  }

  final List<String> tickThreads = new CopyOnWriteArrayList<>();
  SyncTimerSweeper sweeper;

  SyncTimerSweeper sweeper(boolean scheduling) {
    SyncRedisRepository repository = mock(SyncRedisRepository.class);
    when(repository.due(anyInt(), anyLong()))
        .thenAnswer(
            invocation -> {
              tickThreads.add(Thread.currentThread().getName());
              return new DueTimers(0, 0, List.of());
            });
    return new SyncTimerSweeper(
        repository,
        mock(SyncScriptRunner.class),
        mock(SyncInitializer.class),
        mock(SyncBroadcaster.class),
        mock(SyncLoadMonitor.class),
        mock(SyncMetrics.class),
        properties(scheduling));
  }

  @AfterEach
  void stop() {
    if (sweeper != null) {
      sweeper.stop();
    }
  }

  @Test
  @DisplayName("#82 기동하면 sync-sweep 스레드 하나가 1초 고정 지연으로 돌고, stop() 뒤 틱 0, start()로 다시 돈다")
  void sweepThreadLifecycle() throws Exception {
    sweeper = sweeper(true);

    sweeper.start();
    Thread.sleep(2_300);
    int firstRun = tickThreads.size();

    assertThat(firstRun).isBetween(1, 3);
    assertThat(tickThreads).containsOnly(SyncTimerSweeper.THREAD_NAME);
    assertThat(
            Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().equals(SyncTimerSweeper.THREAD_NAME))
                .count())
        .isEqualTo(1);
    assertThat(sweeper.getPhase()).isEqualTo(2147481855);

    sweeper.stop();
    int afterStop = tickThreads.size();
    Thread.sleep(1_500);
    assertThat(tickThreads).hasSize(afterStop);
    assertThat(sweeper.isRunning()).isFalse();

    sweeper.start();
    Thread.sleep(1_500);
    assertThat(tickThreads.size()).isGreaterThan(afterStop);
  }

  @Test
  @DisplayName("스케줄을 끄면 틱이 돌지 않고 sweepOnce()만 부른 스레드에서 돈다")
  void schedulingDisabled() throws Exception {
    sweeper = sweeper(false);

    sweeper.start();
    Thread.sleep(1_300);
    sweeper.sweepOnce();

    assertThat(tickThreads).containsExactly(Thread.currentThread().getName());
  }
}
