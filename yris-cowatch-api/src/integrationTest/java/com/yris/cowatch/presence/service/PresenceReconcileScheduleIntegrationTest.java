package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 1분 대조의 주기 실행 — 켜 두면 대조가 전용 스레드에서 스스로 돌고, 멈췄다 다시 켜도 이어 돈다.
 *
 * <p>다른 통합 테스트는 대조 주기를 꺼 둔다. 이 클래스만 짧은 주기로 켜고, 끝나면 대조 빈을 멈춰 켜진 주기가 뒤 클래스의 Redis를 건드리지 않게 한다.
 */
@SpringBootTest
@ActiveProfiles("stub")
@Import(TestcontainersConfiguration.class)
class PresenceReconcileScheduleIntegrationTest {

  @Autowired PresenceReconciler reconciler;
  @Autowired StringRedisTemplate redis;

  @DynamicPropertySource
  static void reconcileOften(DynamicPropertyRegistry registry) {
    registry.add("yris.presence.reconcile.enabled", () -> "true");
    registry.add("yris.presence.reconcile.initial-delay", () -> "100ms");
    registry.add("yris.presence.reconcile.interval", () -> "300ms");
    registry.add("yris.presence.reconcile.lock-ttl", () -> "300ms");
  }

  /**
   * 앞 클래스의 대조가 남긴 잠금(수명 60초)을 지운다 — 공유 Redis에 남아 있으면 이 클래스의 주기 대조가 잠금을 못 잡아 한 번도 돌지 못한다. 켜진 스케줄이 먼저
   * 잡았을 수 있으니 스케줄을 멈추고 지운 뒤 다시 켠다.
   */
  @BeforeEach
  void clearLeftoverLock() {
    reconciler.stop();
    redis.delete(PresenceRedisKeys.RECONCILE_LOCK);
    reconciler.start();
  }

  @AfterEach
  void stopSchedule() {
    reconciler.stop();
    redis.delete(PresenceRedisKeys.RECONCILE_LOCK);
  }

  private static List<CapturedLogs.Event> rounds(CapturedLogs logs) {
    return logs.events().stream().filter(e -> e.message().equals("room.close.reconcile")).toList();
  }

  @Test
  @DisplayName("켜 두면 대조가 presence-reconcile 스레드에서 스스로 돌아 색인의 형식 이상 원소를 지운다")
  void runsOnItsOwnThread() {
    try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
      redis.opsForSet().add(PresenceRedisKeys.ROOMS, "junk-scheduled");

      Awaitility.await()
          .atMost(Duration.ofSeconds(10))
          .until(() -> !redis.opsForSet().isMember(PresenceRedisKeys.ROOMS, "junk-scheduled"));

      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !rounds(logs).isEmpty());
      assertThat(rounds(logs))
          .extracting(CapturedLogs.Event::threadName)
          .containsOnly(PresenceReconciler.THREAD_NAME);
    }
  }

  @Test
  @DisplayName("멈추면 대조가 더 돌지 않고, 다시 켜면 전용 스레드에서 다시 돈다")
  void restartsAfterStop() throws Exception {
    reconciler.stop();
    assertThat(reconciler.isRunning()).isFalse();
    try (CapturedLogs logs = CapturedLogs.of(PresenceReconciler.class)) {
      Thread.sleep(800);
      assertThat(rounds(logs)).isEmpty();

      reconciler.start();

      Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> !rounds(logs).isEmpty());
      assertThat(rounds(logs))
          .extracting(CapturedLogs.Event::threadName)
          .containsOnly(PresenceReconciler.THREAD_NAME);
      assertThat(reconciler.isRunning()).isTrue();
    }
  }
}
