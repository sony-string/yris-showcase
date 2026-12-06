package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.connect;
import static com.yris.cowatch.common.realtime.BridgeTestKit.counter;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.gauge;
import static com.yris.cowatch.common.realtime.BridgeTestKit.queueNames;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static com.yris.cowatch.common.realtime.BridgeTestKit.subscribeRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.timerCount;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topic;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topology;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.ControlPublishException;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState;
import com.yris.cowatch.common.event.rabbit.BridgeTopology;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingAudit;
import com.yris.cowatch.common.realtime.BridgeProbes.HookedBindingChannel;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 브로커가 멈춘 동안과 돌아온 뒤 — 발행·회수·묶기가 곧바로 돌아오는가, 헬스가 그대로인가, 브로커 없이 기동하는가, 돌아오면 다시 묶고 감사를 한 번 돌리는가.
 *
 * <p>브로커를 멈췄다 켜는 데 십수 초가 걸려, 한 번만 멈췄다 켜며 본 것을 적어 두고 테스트마다 그 기록을 단언한다. 브로커는 모든 테스트가 같이 쓰므로 멈춘 동안 다른
 * 테스트가 돌지 않아야 한다(테스트는 순차 실행).
 */
class BridgeBrokerDownIntegrationTest {

  /** 연결 게이지 한 쌍. */
  private record Gauges(double consume, double publish) {}

  private static ConfigurableApplicationContext s1;
  private static ConfigurableApplicationContext startedWithoutBroker;
  private static StompTestClient subscriber;

  private static String room;
  private static String boundWhileDown;

  private static Gauges before;
  private static Gauges down;
  private static Gauges after;
  private static int healthWhileDown;
  private static String healthBodyWithoutBroker;
  private static final List<Long> PUBLISH_MICROS = new ArrayList<>();
  private static final List<Throwable> PUBLISH_FAILURES = new ArrayList<>();
  private static double disconnectedPublishes;
  private static ControlPublishException revokeFailure;
  private static long revokeMillis;
  private static long disconnectedConfirms;
  private static BindStatus acquireStatus;
  private static long acquireMillis;
  private static long bindCallsWhileDown;
  private static boolean subscribedWithoutBroker;
  private static long recoveredWithinMillis;
  private static int auditsAfterRecovery;
  private static boolean auditRanAfterRebind;
  private static double rebindsOnConnect;

  @BeforeAll
  static void stopAndStartBroker() throws Exception {
    s1 = BridgeServers.start();
    awaitConnected(s1);
    room = createRoom(s1, U1);
    boundWhileDown = createRoom(s1);
    before = gauges();
    double rebindsBefore = counter(s1, "yris.bridge.rebind", "trigger", "connect");
    HookedBindingChannel channel = s1.getBean(HookedBindingChannel.class);
    CountingAudit audit = s1.getBean(CountingAudit.class);
    BridgeConnectionState state = s1.getBean(BridgeConnectionState.class);
    int auditsBefore;
    long startedNanos;

    TestcontainersConfiguration.rabbitCtl("stop_app");
    try {
      Awaitility.await()
          .atMost(Duration.ofSeconds(30))
          .until(
              () ->
                  !state.consumeConnected()
                      && state.publish() == BridgeConnectionState.Publish.DISCONNECTED);
      down = gauges();
      healthWhileDown = health(s1).statusCode();

      RoomEventBus bus = s1.getBean(RoomEventBus.class);
      // 끊김 경로를 한 번 데운다(첫 지표 등록·클래스 로딩) — 이 호출은 재지도 세지도 않는다.
      try {
        bus.publish(room, "room", "room.viewer-count", Map.of("viewerCount", -1));
      } catch (RuntimeException e) {
        PUBLISH_FAILURES.add(e);
      }
      double publishBase = counter(s1, "yris.bridge.publish.failed", "reason", "disconnected");
      for (int i = 0; i < 3; i++) {
        long started = System.nanoTime();
        try {
          bus.publish(room, "room", "room.viewer-count", Map.of("viewerCount", i));
        } catch (RuntimeException e) {
          PUBLISH_FAILURES.add(e);
        }
        PUBLISH_MICROS.add((System.nanoTime() - started) / 1_000);
      }
      disconnectedPublishes =
          counter(s1, "yris.bridge.publish.failed", "reason", "disconnected") - publishBase;

      ControlPublisher control = s1.getBean(ControlPublisher.class);
      try {
        control.publishRevoke(room, UUID.randomUUID());
      } catch (ControlPublishException e) {
        // 데우기 — 재지도 세지도 않는다.
      }
      long confirmsBase =
          timerCount(s1, "yris.bridge.control.confirm", "kind", "revoke", "result", "disconnected");
      long started = System.nanoTime();
      try {
        control.publishRevoke(room, U3);
      } catch (ControlPublishException e) {
        revokeFailure = e;
      }
      revokeMillis = (System.nanoTime() - started) / 1_000_000;
      disconnectedConfirms =
          timerCount(s1, "yris.bridge.control.confirm", "kind", "revoke", "result", "disconnected")
              - confirmsBase;

      RoomBinding binding = s1.getBean(RoomBinding.class);
      String warmRoom = createRoom(s1);
      binding.acquire(warmRoom);
      binding.release(warmRoom);
      channel.reset();
      started = System.nanoTime();
      acquireStatus = binding.acquire(boundWhileDown);
      acquireMillis = (System.nanoTime() - started) / 1_000_000;
      bindCallsWhileDown = channel.binds(boundWhileDown);

      startedWithoutBroker = BridgeServers.start();
      healthBodyWithoutBroker = health(startedWithoutBroker).body();
      subscriber = connect(startedWithoutBroker, U1);
      subscriber.keepAlive(Duration.ofSeconds(4));
      subscribeRoom(subscriber, room);
      subscribedWithoutBroker = true;
      auditsBefore = audit.runNowCalls.get();
    } finally {
      TestcontainersConfiguration.rabbitCtl("start_app");
      startedNanos = System.nanoTime();
    }

    RabbitRoomBinding lateBinding = startedWithoutBroker.getBean(RabbitRoomBinding.class);
    Awaitility.await().atMost(Duration.ofSeconds(30)).until(() -> lateBinding.confirmed(room));
    recoveredWithinMillis = (System.nanoTime() - startedNanos) / 1_000_000;
    awaitConnected(s1);
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> s1.getBean(RabbitRoomBinding.class).confirmed(boundWhileDown));
    // 첫 감사를 기다린 뒤, 늦게 한 번 더 도는지 재시도 주기(1초) 두 번을 넘겨 본다.
    Awaitility.await()
        .atMost(Duration.ofSeconds(10))
        .until(() -> audit.runNowCalls.get() - auditsBefore >= 1);
    Thread.sleep(2000);
    after = gauges();
    auditsAfterRecovery = audit.runNowCalls.get() - auditsBefore;
    auditRanAfterRebind =
        !audit.runNowNanos.isEmpty()
            && !channel.boundNanos.isEmpty()
            && audit.runNowNanos.getLast() > channel.boundNanos.getLast();
    rebindsOnConnect = counter(s1, "yris.bridge.rebind", "trigger", "connect") - rebindsBefore;
  }

  @AfterAll
  static void stopServers() {
    if (subscriber != null) {
      subscriber.close();
    }
    s1.getBean(RoomBinding.class).release(boundWhileDown);
    if (startedWithoutBroker != null) {
      startedWithoutBroker.close();
    }
    s1.close();
    // 닫은 문맥을 정적 필드에 남기면 테스트 JVM이 끝날 때까지 힙에서 빠지지 않는다.
    subscriber = null;
    startedWithoutBroker = null;
    s1 = null;
  }

  private static Gauges gauges() {
    return new Gauges(
        gauge(s1, "yris.bridge.connected", "connection", "consume"),
        gauge(s1, "yris.bridge.connected", "connection", "publish"));
  }

  private static HttpResponse<String> health(ConfigurableApplicationContext server)
      throws Exception {
    return HttpClient.newHttpClient()
        .send(
            HttpRequest.newBuilder(
                    URI.create(
                        "http://localhost:" + BridgeServers.port(server) + "/actuator/health"))
                .build(),
            HttpResponse.BodyHandlers.ofString());
  }

  @Test
  @DisplayName("연결 게이지는 소비·발행 모두 붙어 있을 때 1, 브로커가 멈추면 0, 돌아오면 다시 1이다")
  void connectedGaugesFollowBroker() {
    assertThat(before).isEqualTo(new Gauges(1, 1));
    assertThat(down).isEqualTo(new Gauges(0, 0));
    assertThat(after).isEqualTo(new Gauges(1, 1));
  }

  @Test
  @DisplayName("브로커가 멈춘 동안에도 헬스는 200이다")
  void healthStaysUpWhileBrokerIsDown() {
    assertThat(healthWhileDown).isEqualTo(200);
  }

  @Test
  @DisplayName("발행 연결이 끊긴 동안의 발행 세 번은 예외 없이 5ms 안에 돌아오고 publish.failed{disconnected}가 3 오른다")
  void publishReturnsAtOnceWhileDisconnected() {
    assertThat(PUBLISH_FAILURES).isEmpty();
    assertThat(disconnectedPublishes).isEqualTo(3);
    assertThat(PUBLISH_MICROS).allSatisfy(micros -> assertThat(micros).isLessThanOrEqualTo(5000));
  }

  @Test
  @DisplayName(
      "발행 연결이 끊긴 동안의 회수 발행은 50ms 안에 예외로 끝나고(확인 상한 150ms를 기다리지 않음) control.confirm{result=disconnected}를 남긴다")
  void revokeFailsAtOnceWhileDisconnected() {
    assertThat(revokeFailure).isNotNull();
    assertThat(revokeFailure.result()).isEqualTo("disconnected");
    assertThat(revokeMillis).isLessThanOrEqualTo(50);
    assertThat(disconnectedConfirms).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "소비 연결이 끊긴 동안의 묶기는 50ms 안에 미확인으로 돌아오고(묶기 상한 1초를 기다리지 않음) 브로커를 부르지 않는다 "
          + "— 다시 붙으면 그 방이 묶이고, 묶은 뒤에 감사가 정확히 한 번 돌며 rebind{connect}가 1 오른다")
  void bindsAfterReconnectAndAuditsOnce() {
    assertThat(acquireStatus).isEqualTo(BindStatus.UNCONFIRMED);
    assertThat(acquireMillis).isLessThanOrEqualTo(50);
    assertThat(bindCallsWhileDown).isZero();
    assertThat(s1.getBean(RabbitRoomBinding.class).references(boundWhileDown)).isEqualTo(1);
    assertThat(roomKeys(s1, boundWhileDown))
        .containsExactly(
            "control:control.room." + boundWhileDown, "realtime:room." + boundWhileDown);
    assertThat(auditsAfterRecovery).isEqualTo(1);
    assertThat(auditRanAfterRebind).isTrue();
    assertThat(rebindsOnConnect).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "브로커 없이 기동해도 뜨고 헬스는 200(브로커·Redis·DB 항목 없음)이며 구독을 받아 준다 — 브로커가 돌아오면 10초 안에 붙어 큐를 선언하고 그 방을 묶어, 그 뒤 이벤트가 구독자에게 간다")
  void startsWithoutBrokerAndCatchesUp() throws Exception {
    assertThat(healthBodyWithoutBroker).contains("\"status\":\"UP\"");
    assertThat(healthBodyWithoutBroker).doesNotContain("rabbit", "redis", "db");
    assertThat(subscribedWithoutBroker).isTrue();
    assertThat(recoveredWithinMillis).isLessThanOrEqualTo(10_000);
    BridgeTopology topology = topology(startedWithoutBroker);
    assertThat(queueNames())
        .contains(topology.realtimeQueue(), topology.controlQueue(), topology.droppedQueue());
    assertThat(roomKeys(startedWithoutBroker, room))
        .containsExactly("control:control.room." + room, "realtime:room." + room);

    s1.getBean(RoomEventBus.class).publish(room, "room", "after-broker-back", Map.of());

    subscriber.await(f -> f.is("MESSAGE") && f.body().contains("after-broker-back"));
    assertThat(subscriber.messages(topic(room, "room"))).hasSize(1);
  }
}
