package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.QUIET;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.counter;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.gauge;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static com.yris.cowatch.common.realtime.BridgeTestKit.timerCount;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.ControlPublishException;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingCommandHandler;
import com.yris.cowatch.common.realtime.BridgeProbes.ProbedChatDelivery;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 브로커가 발행을 막은 동안(메모리 경보) — 발행이 부른 스레드를 막지 않는가, 대기열이 상한에서 멈추는가, 오래된 것을 버리는가, 제어 발행이 곧바로 실패하고 소비 쪽은
 * 그대로 도는가. 서버 두 대(S1·S2), S1이 낸다.
 *
 * <p>브로커는 경보 중에 발행하는 연결만 막고, 막았다는 통지도 그때 보낸다. 그래서 경보를 건 뒤 아무도 구독하지 않는 방으로 한 건을 내어 S1의 발행 연결이 막힌 것을
 * 확인한 다음에 본다. 경보는 모든 테스트가 같이 쓰는 브로커에 걸리므로 {@code finally}에서 푼다.
 */
class BridgePublishBlockedIntegrationTest {

  private static ConfigurableApplicationContext s1;
  private static ConfigurableApplicationContext s2;

  private final List<String> bound = new ArrayList<>();

  @BeforeAll
  static void startServers() {
    s1 = BridgeServers.start();
    s2 = BridgeServers.start();
    awaitConnected(s1);
    awaitConnected(s2);
  }

  @AfterAll
  static void stopServers() {
    s2.close();
    s1.close();
    // 닫은 문맥을 정적 필드에 남기면 테스트 JVM이 끝날 때까지 힙에서 빠지지 않는다.
    s2 = null;
    s1 = null;
  }

  @AfterEach
  void reset() {
    bound.forEach(s2.getBean(RoomBinding.class)::release);
    bound.clear();
    s2.getBean(ProbedChatDelivery.class).reset();
    s2.getBean(CountingCommandHandler.class).reset();
  }

  private static RoomEventBus bus() {
    return s1.getBean(RoomEventBus.class);
  }

  private static BridgeConnectionState.Publish publishState() {
    return s1.getBean(BridgeConnectionState.class).publish();
  }

  /** 경보를 걸고 S1의 발행 연결이 막힐 때까지 기다린다. */
  private static void block() {
    TestcontainersConfiguration.rabbitCtl("set_vm_memory_high_watermark", "0");
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .pollInterval(Duration.ofMillis(100))
        .until(
            () -> {
              if (publishState() == BridgeConnectionState.Publish.BLOCKED) {
                return true;
              }
              bus().publish("no-subscriber", "room", "probe", Map.of());
              return false;
            });
  }

  /** 경보를 풀고 막힘이 풀려 발행 대기열이 빌 때까지 기다린다. */
  private static void unblock() {
    TestcontainersConfiguration.rabbitCtl("set_vm_memory_high_watermark", "0.6");
    Awaitility.await()
        .atMost(Duration.ofSeconds(20))
        .until(
            () ->
                publishState() == BridgeConnectionState.Publish.CONNECTED
                    && gauge(s1, "yris.bridge.publish.queue") == 0);
  }

  /** 발행 n번의 반환 시간 가운데 99번째 백분위(마이크로초). */
  private static long p99Micros(String room, int count) {
    long[] micros = new long[count];
    for (int i = 0; i < count; i++) {
      long started = System.nanoTime();
      bus().publish(room, "room", "room.viewer-count", Map.of("viewerCount", i));
      micros[i] = (System.nanoTime() - started) / 1_000;
    }
    java.util.Arrays.sort(micros);
    return micros[count * 99 / 100 - 1];
  }

  private String boundOnS2() throws Exception {
    String room = createRoom(s1);
    assertThat(s2.getBean(RoomBinding.class).acquire(room)).isEqualTo(BindStatus.CONFIRMED);
    bound.add(room);
    return room;
  }

  @Test
  @DisplayName("발행 1,000번의 반환 시간 p99는 브로커가 정상일 때도, 발행을 막은 동안에도 5ms 이하다")
  void publishNeverBlocksCaller() throws Exception {
    String room = createRoom(s1);

    long normal = p99Micros(room, 1000);
    long blocked;
    block();
    try {
      blocked = p99Micros(room, 1000);
    } finally {
      unblock();
    }

    assertThat(normal).isLessThanOrEqualTo(5000);
    assertThat(blocked).isLessThanOrEqualTo(5000);
  }

  @Test
  @DisplayName("발행을 막은 동안 10,001건을 내면 곧바로 돌아오고, 대기열은 10,000에서 멈추며 넘친 것은 queue-full로 센다")
  void queueStopsAtCapacityWhileBlocked() throws Exception {
    String room = createRoom(s1);
    double fullBefore = counter(s1, "yris.bridge.publish.failed", "reason", "queue-full");
    long p99;
    double queued;

    block();
    try {
      p99 = p99Micros(room, 10_001);
      queued = gauge(s1, "yris.bridge.publish.queue");
    } finally {
      unblock();
    }

    assertThat(p99).isLessThanOrEqualTo(5000);
    assertThat(queued).isLessThanOrEqualTo(10_000);
    assertThat(counter(s1, "yris.bridge.publish.failed", "reason", "queue-full") - fullBefore)
        .isGreaterThanOrEqualTo(1);
  }

  @Test
  @DisplayName("발행을 막은 6초 동안 1초 간격으로 낸 6건 중 넣은 지 5초를 넘긴 것은 stale로 버려지고, 나머지는 막힘이 풀린 뒤 낸 순서대로 도착한다")
  void dropsStaleAfterUnblock() throws Exception {
    String room = boundOnS2();
    ProbedChatDelivery delivery = s2.getBean(ProbedChatDelivery.class);
    delivery.mode = ProbedChatDelivery.Mode.RECORD;
    double staleBefore = counter(s1, "yris.bridge.publish.failed", "reason", "stale");

    block();
    try {
      for (int i = 1; i <= 6; i++) {
        bus().publish(room, "chat", "chat.message", Map.of("i", "e" + i));
        Thread.sleep(1000);
      }
      assertThat(delivery.recorded).isEmpty();
    } finally {
      unblock();
    }

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !delivery.recorded.isEmpty());
    Thread.sleep(QUIET.toMillis());
    List<String> received =
        delivery.recorded.stream()
            .map(delivered -> delivered.element().get("i").asString())
            .toList();
    int stale = 6 - received.size();
    assertThat(stale).isGreaterThanOrEqualTo(1);
    assertThat(received)
        .containsExactlyElementsOf(
            IntStream.rangeClosed(stale + 1, 6).mapToObj(i -> "e" + i).toList());
    // 막힘을 확인하려고 낸 것 가운데 대기열에 남아 있던 것도 함께 버려진다.
    assertThat(counter(s1, "yris.bridge.publish.failed", "reason", "stale") - staleBefore)
        .isGreaterThanOrEqualTo(stale);
  }

  @Test
  @DisplayName(
      "발행을 막은 동안의 회수 발행은 10ms 안에 예외로 끝나고(result=blocked), 그동안에도 S2는 제어 큐의 명령을 집행하고 새 방을 묶는다 — 소비 연결은 막히지 않는다")
  void controlFailsFastWhileConsumersKeepWorking() throws Exception {
    String room = boundOnS2();
    String newRoom = createRoom(s1);
    CountingCommandHandler handler = s2.getBean(CountingCommandHandler.class);
    SimpleMessageListenerContainer control =
        s2.getBean("bridgeControlContainer", SimpleMessageListenerContainer.class);
    long blockedBefore =
        timerCount(s1, "yris.bridge.control.confirm", "kind", "revoke", "result", "blocked");
    ControlPublishException failure;
    long tookMillis;
    BindStatus status;
    List<String> keys;

    // 막히기 전에 낸 명령을 S2가 막힌 동안 받게 한다 — 경보 중에는 누구도 새로 낼 수 없다.
    control.stop();
    try {
      s1.getBean(ControlPublisher.class).publishRevoke(room, U3);
      block();
      try {
        long started = System.nanoTime();
        failure =
            catchThrowableOfType(
                ControlPublishException.class,
                () -> s1.getBean(ControlPublisher.class).publishRevoke(room, U3));
        tookMillis = (System.nanoTime() - started) / 1_000_000;

        control.start();
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !handler.revokes.isEmpty());
        status = s2.getBean(RoomBinding.class).acquire(newRoom);
        bound.add(newRoom);
        keys = roomKeys(s2, newRoom);
      } finally {
        unblock();
      }
    } finally {
      if (!control.isRunning()) {
        control.start();
      }
    }

    assertThat(failure).isNotNull();
    assertThat(failure.result()).isEqualTo("blocked");
    assertThat(tookMillis).isLessThanOrEqualTo(10);
    assertThat(
            timerCount(s1, "yris.bridge.control.confirm", "kind", "revoke", "result", "blocked")
                - blockedBefore)
        .isEqualTo(1);
    assertThat(handler.revokes).containsExactly(room + " " + U3);
    assertThat(status).isEqualTo(BindStatus.CONFIRMED);
    assertThat(keys).containsExactly("control:control.room." + newRoom, "realtime:room." + newRoom);
  }
}
