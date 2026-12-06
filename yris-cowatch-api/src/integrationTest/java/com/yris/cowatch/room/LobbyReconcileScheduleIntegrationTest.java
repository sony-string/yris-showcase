package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.service.LobbyReconciler;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 주기 대조 — 대체 프로파일로 뜬 앱이 스스로 대조를 돌려 로비를 채우는지, 그 대조가 전용 스레드에서 도는지.
 *
 * <p>다른 통합 테스트는 대조 주기를 꺼 둔다. 이 클래스만 켜고, 끝나면 대조 빈을 멈춰 켜진 주기가 뒤 클래스의 Redis·RDS를 건드리지 않게 한다. 컨텍스트를 닫지
 * 않는다 — 컨테이너를 빈으로 올린 컨텍스트를 닫으면 공유 컨테이너가 멈춘다.
 */
class LobbyReconcileScheduleIntegrationTest extends LobbyIntegrationTestSupport {

  @Autowired LobbyReconciler reconciler;

  @AfterEach
  void stopSchedule() {
    reconciler.stop();
  }

  @DynamicPropertySource
  static void reconcileOften(DynamicPropertyRegistry registry) {
    registry.add("yris.lobby.reconcile-enabled", () -> "true");
    registry.add("yris.lobby.reconcile-initial-delay", () -> "100ms");
    registry.add("yris.lobby.reconcile-interval", () -> "300ms");
    // 잠금 수명은 운영처럼 주기와 같게 둔다. 운영 값(30초)을 두면 기동 직후 첫 대조가 테스트 준비의 비움과 고정 방 재적재 사이에 끼었을 때 빈
    // 로비를 보고 잠금을 30초 쥐어, 기다리는 동안 다음 대조가 오지 않는다.
    registry.add("yris.lobby.reconcile-lock-ttl", () -> "300ms");
  }

  @Test
  @DisplayName("대체 프로파일로 뜬 뒤 첫 대조가 돌면 로비에 R1·R2가 있고 R3은 없으며, 대조는 전용 스레드에서 돈다")
  void fillsLobbyOnItsOwnThread() {
    try (CapturedLogs logs = CapturedLogs.of(LobbyReconciler.class)) {
      Awaitility.await()
          .atMost(Duration.ofSeconds(10))
          .untilAsserted(
              () -> assertThat(roomIds(lobby())).contains(StubFixtures.R1, StubFixtures.R2));

      assertThat(roomIds(lobby())).doesNotContain(StubFixtures.R3);
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(logs.events()).isNotEmpty());
      assertThat(logs.events())
          .extracting(CapturedLogs.Event::threadName)
          .containsOnly("lobby-reconcile");
    }
  }

  @Test
  @DisplayName("빈 로비를 본 대조가 잠금을 쥔 뒤 고정 방이 다시 들어와도, 다음 주기의 대조가 로비에 R1·R2를 채운다")
  void nextRoundFillsLobbyAfterEmptyRound() {
    reconciler.stop();
    databaseCleaner.clear();
    flushRedis();
    assertThat(reconciler.reconcile()).isTrue();
    assertThat(roomIds(lobby())).isEmpty();

    fixtures.reset();
    reconciler.start();

    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(
            () -> assertThat(roomIds(lobby())).contains(StubFixtures.R1, StubFixtures.R2));
  }
}
