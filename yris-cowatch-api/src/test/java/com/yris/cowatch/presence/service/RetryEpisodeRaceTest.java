package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import com.yris.cowatch.common.profile.GuestRoomNaming;
import com.yris.cowatch.common.realtime.LocalSessionRegistry;
import com.yris.cowatch.common.usage.UsageEventRecorder;
import com.yris.cowatch.presence.PresenceTestProperties;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.RemoveResult;
import com.yris.cowatch.presence.repository.WebRemoveResult;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.RedisConnectionFailureException;

/**
 * 재시도 한 차례의 시작·비움 로그 — 훅 스레드 여럿이 실패한 쌍을 넣는 동안 스윕 스레드가 목록을 맞춰도 시작과 비움이 번갈아 나오고, 비움은 목록이 정말 빌 때만 나온다.
 * 수집기는 로그 쓰기가 느린 것처럼 잠깐 멈춘 뒤(시작은 스윕 한 바퀴보다 길게) 그 순간의 목록 쌍 수를 읽고 적는다 — 전이와 로그 사이가 벌어지면 그 틈에 다른 스레드의
 * 전이가 끼어든다. 저장소·로컬 표는 대역이다.
 *
 * <p>한 판에 나오는 재시도 차례 수는 CPU 속도에 달렸다 — 느린 러너에선 훅이 넣는 속도가 스윕이 비우는 속도를 넘어 목록이 좀처럼 비지 않아 한 판이 한두 차례로
 * 끝난다. 그래서 경합이 충분히(전환 20번 넘게) 일어날 때까지 같은 판을 되풀이하고, 판마다 끝은 비움으로 닫혀 판을 이어도 시작·비움이 번갈아 나온다.
 */
class RetryEpisodeRaceTest {

  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final int HOOKS = 8;
  private static final int RELEASES_PER_HOOK = 500;
  private static final long SLOW_STARTED_NANOS = 2_000_000;
  private static final long SLOW_CLEARED_NANOS = 300_000;
  private static final int MAX_ROUNDS = 30;

  /** 로그 한 줄과 그 순간의 목록 쌍 수. */
  private record Transition(String state, int pendingAtLog) {}

  @Test
  @DisplayName("훅 스레드 여덟이 넣고 스윕 스레드가 맞추기를 겹쳐도 시작·비움이 번갈아 나오고, 비움은 목록이 빈 순간에만 나오며 끝에는 비움으로 닫힌다")
  void startedAndClearedAlternate() throws Exception {
    PresenceRedisRepository repository =
        mock(PresenceRedisRepository.class, withSettings().stubOnly());
    LocalSessionRegistry registry = mock(LocalSessionRegistry.class, withSettings().stubOnly());
    when(registry.instanceId()).thenReturn("cw-000000000001");
    when(registry.hasPair(anyString(), anyString())).thenReturn(false);
    PresenceService service =
        new PresenceService(
            repository,
            registry,
            mock(ViewerCountPublisher.class, withSettings().stubOnly()),
            new PresenceMetrics(new SimpleMeterRegistry()),
            PresenceTestProperties.withRetryMaxPairs(1_000_000),
            Clock.fixed(Instant.ofEpochMilli(1_790_000_000_000L), ZoneOffset.UTC),
            mock(UsageEventRecorder.class),
            mock(GuestRoomNaming.class));
    Set<Thread> hooks = ConcurrentHashMap.newKeySet();
    RemoveResult absent = new RemoveResult(RemoveResult.Outcome.ABSENT, false, 0, false, false);
    when(repository.remove(anyString(), anyString(), anyString(), any()))
        .thenAnswer(
            invocation -> {
              if (hooks.contains(Thread.currentThread())) {
                throw new RedisConnectionFailureException("down");
              }
              return absent;
            });
    when(repository.removeWeb(anyString(), anyString(), anyString(), any()))
        .thenReturn(new WebRemoveResult(RemoveResult.Outcome.ABSENT, false));

    List<Transition> transitions = new CopyOnWriteArrayList<>();
    AppenderBase<ILoggingEvent> probe =
        new AppenderBase<>() {
          @Override
          protected void append(ILoggingEvent event) {
            if (!"presence.retry".equals(event.getFormattedMessage())) {
              return;
            }
            event.getKeyValuePairs().stream()
                .filter(pair -> pair.key.equals("state"))
                .map(pair -> String.valueOf(pair.value))
                .filter(state -> !state.equals("overflow"))
                .forEach(
                    state -> {
                      LockSupport.parkNanos(
                          state.equals("started") ? SLOW_STARTED_NANOS : SLOW_CLEARED_NANOS);
                      transitions.add(new Transition(state, service.retryPending()));
                    });
          }
        };
    Logger logger = (Logger) LoggerFactory.getLogger(PresenceService.class);
    probe.start();
    logger.addAppender(probe);
    try {
      for (int round = 0; round < MAX_ROUNDS && transitions.size() <= 20; round++) {
        overlapRound(service, hooks, round);
      }
    } finally {
      logger.detachAppender(probe);
      probe.stop();
    }

    assertThat(transitions).hasSizeGreaterThan(20);
    for (int i = 0; i < transitions.size(); i++) {
      Transition transition = transitions.get(i);
      assertThat(transition.state()).as("로그 %d", i).isEqualTo(i % 2 == 0 ? "started" : "cleared");
      if (transition.state().equals("cleared")) {
        assertThat(transition.pendingAtLog()).as("비움 로그 %d의 목록 쌍 수", i).isZero();
      } else {
        assertThat(transition.pendingAtLog()).as("시작 로그 %d의 목록 쌍 수", i).isPositive();
      }
    }
    assertThat(transitions.getLast().state()).isEqualTo("cleared");
  }

  /** 한 판 — 훅 스레드들이 실패한 쌍을 넣는 동안 스윕 스레드가 목록을 맞추고, 훅이 끝나면 목록을 다 비워 비움으로 닫는다. */
  private static void overlapRound(PresenceService service, Set<Thread> hooks, int round)
      throws InterruptedException {
    AtomicBoolean stop = new AtomicBoolean();
    Thread sweeper =
        Thread.ofPlatform()
            .start(
                () -> {
                  while (!stop.get()) {
                    service.processRetries();
                    LockSupport.parkNanos(50_000);
                  }
                });
    List<Thread> workers = new ArrayList<>();
    for (int h = 0; h < HOOKS; h++) {
      int hook = h;
      Random random = new Random(round * HOOKS + h);
      Thread worker =
          Thread.ofPlatform()
              .unstarted(
                  () -> {
                    for (int i = 0; i < RELEASES_PER_HOOK; i++) {
                      service.onRoomReleased("c" + round + "-" + hook + "-" + i, USER, ROOM);
                      LockSupport.parkNanos(random.nextInt(2_000_000));
                    }
                  });
      hooks.add(worker);
      workers.add(worker);
    }
    workers.forEach(Thread::start);
    for (Thread worker : workers) {
      worker.join();
    }
    stop.set(true);
    sweeper.join();
    while (service.retryPending() > 0) {
      service.processRetries();
    }
    service.processRetries();
  }
}
