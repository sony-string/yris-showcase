package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.QUIET;
import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.counter;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.queueNames;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static com.yris.cowatch.common.realtime.BridgeTestKit.timerCount;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topology;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.ControlPublishException;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState;
import com.yris.cowatch.common.event.rabbit.BridgeTopology;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingAudit;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingCommandHandler;
import com.yris.cowatch.common.realtime.BridgeProbes.HookedBindingChannel;
import com.yris.cowatch.common.realtime.BridgeProbes.ProbedChatDelivery;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 브로커 연결이 끊겼다 다시 붙거나 큐·익스체인지가 사라졌을 때 — 자원을 다시 선언하고, 접속자가 있는 방만 다시 묶고, 감사를 한 번 돌리는가. 서버 두 대(S1·S2).
 *
 * <p>S2의 방 바인딩을 직접 부른다. 연결 끊기는 브로커의 모든 연결에 걸린다(모든 테스트가 같이 쓰는 브로커).
 */
class BridgeReconnectIntegrationTest {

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
    awaitConnected(s1);
    awaitConnected(s2);
    channel().reset();
    bound.forEach(binding()::release);
    bound.clear();
    s2.getBean(ProbedChatDelivery.class).reset();
    s2.getBean(CountingCommandHandler.class).reset();
  }

  private static RabbitRoomBinding binding() {
    return s2.getBean(RabbitRoomBinding.class);
  }

  private static HookedBindingChannel channel() {
    return s2.getBean(HookedBindingChannel.class);
  }

  private static CountingAudit audit() {
    return s2.getBean(CountingAudit.class);
  }

  private String acquired() throws Exception {
    String room = createRoom(s1);
    assertThat(binding().acquire(room)).isEqualTo(BindStatus.CONFIRMED);
    bound.add(room);
    return room;
  }

  private static List<String> bothKeys(String room) {
    return List.of("control:control.room." + room, "realtime:room." + room);
  }

  /** 브로커가 모든 연결을 끊게 하고, S2의 소비 연결이 새 세대로 다시 붙을 때까지 기다린다. */
  private static void closeAllConnections() {
    BridgeConnectionState state = s2.getBean(BridgeConnectionState.class);
    long generation = state.generation();
    TestcontainersConfiguration.rabbitCtl("close_all_connections", "test");
    Awaitility.await()
        .atMost(Duration.ofSeconds(20))
        .until(() -> state.consumeConnected() && state.generation() > generation);
  }

  @Test
  @DisplayName("연결이 끊겼다 다시 붙으면 같은 이름의 큐 셋을 다시 선언하고, 접속자가 있는 방만 다시 묶으며(풀린 방은 묶지 않는다), 감사를 한 번 돌린다")
  void redeclaresAndRebindsReferencedRooms() throws Exception {
    String r1 = acquired();
    String r2 = acquired();
    String r3 = createRoom(s1);
    binding().acquire(r3);
    binding().release(r3);
    BridgeTopology topology = topology(s2);
    int auditsBefore = audit().runNowCalls.get();

    closeAllConnections();

    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> binding().confirmed(r1) && binding().confirmed(r2));
    Thread.sleep(1500);
    assertThat(queueNames())
        .contains(topology.realtimeQueue(), topology.controlQueue(), topology.droppedQueue());
    assertThat(roomKeys(s2, r1)).containsExactlyElementsOf(bothKeys(r1));
    assertThat(roomKeys(s2, r2)).containsExactlyElementsOf(bothKeys(r2));
    assertThat(roomKeys(s2, r3)).isEmpty();
    assertThat(audit().runNowCalls.get() - auditsBefore).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "다시 붙은 뒤의 다시 묶기가 방 잠금을 4초 쥔 동안 다른 연결이 같은 방을 묶으면 잠금 대기 상한(1초) 뒤 잠금이 풀리기 전(2초 "
          + "안)에 미확인으로 돌아오고 참조는 2다 — 잠금이 풀리면 확인되고, 풀기는 둘째에만 브로커를 건드린다")
  void acquireDuringRebindKeepsReference() throws Exception {
    String room = createRoom(s1);
    assertThat(binding().acquire(room)).isEqualTo(BindStatus.CONFIRMED);
    CountDownLatch holding = new CountDownLatch(1);
    AtomicBoolean first = new AtomicBoolean(true);
    channel()
        .beforeBind
        .put(
            room,
            id -> {
              if (first.compareAndSet(true, false)) {
                holding.countDown();
                // 잠금을 대기 상한보다 한참 길게 쥔다 — 「잠금이 풀리기 전에 돌아왔다」와 처리 여유가 갈린다.
                pause(4000);
              }
            });

    closeAllConnections();
    assertThat(holding.await(10, TimeUnit.SECONDS)).isTrue();

    long started = System.nanoTime();
    BindStatus status = binding().acquire(room);
    long took = (System.nanoTime() - started) / 1_000_000;

    assertThat(status).isEqualTo(BindStatus.UNCONFIRMED);
    assertThat(took).isLessThan(2000);
    assertThat(binding().references(room)).isEqualTo(2);
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> binding().confirmed(room));
    assertThat(roomKeys(s2, room)).containsExactlyElementsOf(bothKeys(room));

    binding().release(room);
    assertThat(channel().unbinds(room)).isZero();
    binding().release(room);
    assertThat(channel().unbinds(room)).isEqualTo(1);
    assertThat(binding().tracked(room)).isFalse();
    assertThat(roomKeys(s2, room)).isEmpty();
  }

  @Test
  @DisplayName(
      "연결은 그대로인데 실시간 큐가 지워지면 소비자가 다시 시작하며 큐를 다시 선언하고 방을 다시 묶는다 — 감사 한 번, rebind{consumer-restart} +1, 그 뒤 수신은 정상이다")
  void recoversWhenRealtimeQueueIsDeleted() throws Exception {
    String room = acquired();
    ProbedChatDelivery delivery = s2.getBean(ProbedChatDelivery.class);
    delivery.mode = ProbedChatDelivery.Mode.RECORD;
    BridgeTopology topology = topology(s2);
    long generation = s2.getBean(BridgeConnectionState.class).generation();
    int auditsBefore = audit().runNowCalls.get();
    double restartsBefore = counter(s2, "yris.bridge.rebind", "trigger", "consumer-restart");

    TestcontainersConfiguration.rabbitCtl("delete_queue", topology.realtimeQueue());

    Awaitility.await()
        .atMost(Duration.ofSeconds(15))
        .until(
            () ->
                counter(s2, "yris.bridge.rebind", "trigger", "consumer-restart")
                    == restartsBefore + 1);
    Awaitility.await()
        .atMost(Duration.ofSeconds(15))
        .until(() -> roomKeys(s2, room).equals(bothKeys(room)));
    Thread.sleep(1500);
    s1.getBean(RoomEventBus.class)
        .publish(room, "chat", "chat.message", Map.of("i", "after-restart"));

    Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> !delivery.recorded.isEmpty());
    assertThat(queueNames()).contains(topology.realtimeQueue());
    assertThat(s2.getBean(BridgeConnectionState.class).generation()).isEqualTo(generation);
    assertThat(audit().runNowCalls.get() - auditsBefore).isEqualTo(1);
    assertThat(counter(s2, "yris.bridge.rebind", "trigger", "consumer-restart") - restartsBefore)
        .isEqualTo(1);
  }

  @Test
  @DisplayName(
      "방 익스체인지가 사라진 상태의 회수 발행은 채널이 닫혀 확인을 받지 못하고 예외로 끝난다(result=nack) — 다시 붙어 자원이 다시 선언되면 다음 발행은 성공하고 다른 서버가 집행한다")
  void failsWithNackWhenExchangeIsGoneAndRecovers() throws Exception {
    String room = acquired();
    CountingCommandHandler handler = s2.getBean(CountingCommandHandler.class);
    ControlPublisher publisher = s1.getBean(ControlPublisher.class);
    long nacksBefore =
        timerCount(s1, "yris.bridge.control.confirm", "kind", "revoke", "result", "nack");

    try (Connection connection = rawConnection();
        Channel raw = connection.createChannel()) {
      raw.exchangeDelete(BridgeTopology.ROOMS_EXCHANGE);
    }
    ControlPublishException failure =
        catchThrowableOfType(
            ControlPublishException.class, () -> publisher.publishRevoke(room, U3));
    long nacks =
        timerCount(s1, "yris.bridge.control.confirm", "kind", "revoke", "result", "nack")
            - nacksBefore;

    closeAllConnections();
    awaitConnected(s1);
    Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> binding().confirmed(room));

    assertThatCode(() -> publisher.publishRevoke(room, U3)).doesNotThrowAnyException();
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !handler.revokes.isEmpty());
    Thread.sleep(QUIET.toMillis());
    assertThat(failure).isNotNull();
    assertThat(failure.result()).isEqualTo("nack");
    assertThat(nacks).isEqualTo(1);
    assertThat(handler.revokes).containsExactly(room + " " + U3);
  }

  private static Connection rawConnection() throws Exception {
    ConnectionFactory factory = new ConnectionFactory();
    factory.setHost(TestcontainersConfiguration.rabbitHost());
    factory.setPort(TestcontainersConfiguration.rabbitPort());
    factory.setUsername(TestcontainersConfiguration.rabbitUsername());
    factory.setPassword(TestcontainersConfiguration.rabbitPassword());
    return factory.newConnection("bridge-test-raw");
  }

  private static void pause(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
