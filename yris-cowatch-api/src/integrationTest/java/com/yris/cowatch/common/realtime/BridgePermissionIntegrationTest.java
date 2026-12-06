package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.BridgeTestKit.awaitConnected;
import static com.yris.cowatch.common.realtime.BridgeTestKit.counter;
import static com.yris.cowatch.common.realtime.BridgeTestKit.createRoom;
import static com.yris.cowatch.common.realtime.BridgeTestKit.queueNames;
import static com.yris.cowatch.common.realtime.BridgeTestKit.roomKeys;
import static com.yris.cowatch.common.realtime.BridgeTestKit.topology;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.common.event.ControlPublisher;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.rabbit.BridgeConnectionState;
import com.yris.cowatch.common.event.rabbit.BridgeLifecycle;
import com.yris.cowatch.common.event.rabbit.BridgeTopology;
import com.yris.cowatch.common.event.rabbit.RabbitRoomBinding;
import com.yris.cowatch.common.realtime.BridgeProbes.CountingCommandHandler;
import com.yris.cowatch.common.realtime.BridgeProbes.ProbedChatDelivery;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 운영 앱 계정과 같은 권한({@code ^cowatch\.}만 설정·쓰기·읽기)으로 브리지가 도는가, 바인드가 거부되면 어떻게 되는가.
 *
 * <p>다른 테스트는 브로커 관리자 계정으로 붙어 권한 밖 이름을 써도 드러나지 않는다.
 */
class BridgePermissionIntegrationTest {

  private static final String USER = "cowatch-app";
  private static final String PASSWORD = "cowatch-app-password";
  private static final String OWN_NAMES = "^cowatch\\.";

  /** 익스체인지에만 쓸 수 있다 — 큐에 쓰기가 필요한 바인드가 거부된다. */
  private static final String EXCHANGES_ONLY = "^cowatch\\.(rooms|bridge\\.dropped)$";

  private static ConfigurableApplicationContext admin;

  @BeforeAll
  static void createAppUser() {
    TestcontainersConfiguration.rabbitCtl("add_user", USER, PASSWORD);
    grant(OWN_NAMES);
    admin = BridgeServers.start();
    awaitConnected(admin);
  }

  @AfterAll
  static void deleteAppUser() {
    admin.close();
    // 닫은 문맥을 정적 필드에 남기면 테스트 JVM이 끝날 때까지 힙에서 빠지지 않는다.
    admin = null;
    TestcontainersConfiguration.rabbitCtl("delete_user", USER);
  }

  private static void grant(String write) {
    TestcontainersConfiguration.rabbitCtl(
        "set_permissions", "-p", "/", USER, OWN_NAMES, write, OWN_NAMES);
  }

  private static ConfigurableApplicationContext startAsAppUser() {
    ConfigurableApplicationContext server =
        BridgeServers.start(
            "spring.rabbitmq.username=" + USER, "spring.rabbitmq.password=" + PASSWORD);
    awaitConnected(server);
    return server;
  }

  @Test
  @DisplayName(
      "^cowatch\\. 권한만 가진 계정으로 기동해도 선언·바인드·발행·소비·폐기 전달이 모두 되고, 이름을 브로커가 지은 큐(amq.gen)를 만들지 않는다")
  void worksWithAppUserPermissions() throws Exception {
    ConfigurableApplicationContext server = startAsAppUser();
    try {
      BridgeTopology topology = topology(server);
      String room = createRoom(admin);
      ProbedChatDelivery delivery = server.getBean(ProbedChatDelivery.class);
      delivery.mode = ProbedChatDelivery.Mode.RECORD;
      CountingCommandHandler handler = server.getBean(CountingCommandHandler.class);
      RoomEventBus bus = server.getBean(RoomEventBus.class);

      assertThat(queueNames())
          .contains(topology.realtimeQueue(), topology.controlQueue(), topology.droppedQueue());
      assertThat(server.getBean(RoomBinding.class).acquire(room)).isEqualTo(BindStatus.CONFIRMED);

      bus.publish(room, "chat", "chat.message", Map.of("i", "own"));
      admin.getBean(ControlPublisher.class).publishRevoke(room, U3);
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> !delivery.recorded.isEmpty() && !handler.revokes.isEmpty());
      server.getBean(ControlPublisher.class).publishRevoke(room, U3);

      double overflowBefore = counter(server, "yris.bridge.dropped", "reason", "overflow");
      SimpleMessageListenerContainer realtime =
          server.getBean("bridgeRealtimeContainer", SimpleMessageListenerContainer.class);
      realtime.stop();
      try {
        for (int i = 0; i < 5001; i++) {
          bus.publish(room, "chat", "chat.message", Map.of("i", "flood"));
        }
        Awaitility.await()
            .atMost(Duration.ofSeconds(4))
            .until(
                () ->
                    counter(server, "yris.bridge.dropped", "reason", "overflow")
                        == overflowBefore + 1);
      } finally {
        realtime.start();
      }
      assertThat(queueNames()).noneMatch(name -> name.startsWith("amq.gen"));
    } finally {
      server.close();
    }
  }

  @Test
  @DisplayName("바인드가 권한으로 거부되면 묶기는 예외 없이 미확인으로 돌아오고 참조는 남는다 — 권한이 돌아오면 다음 재시도에 바인딩 둘이 생긴다")
  void deniedBindStaysUnconfirmedUntilGranted() throws Exception {
    // 채널은 한 번 통과한 권한 검사를 기억한다. 그 방 큐에 아직 아무것도 묶지 않은 새 서버로 본다.
    ConfigurableApplicationContext server = startAsAppUser();
    try {
      String room = createRoom(admin);
      RabbitRoomBinding binding = server.getBean(RabbitRoomBinding.class);

      grant(EXCHANGES_ONLY);
      BindStatus status;
      try {
        status = binding.acquire(room);
        assertThat(roomKeys(server, room)).isEmpty();
      } finally {
        grant(OWN_NAMES);
      }

      Awaitility.await().atMost(Duration.ofMillis(1500)).until(() -> binding.confirmed(room));
      assertThat(status).isEqualTo(BindStatus.UNCONFIRMED);
      assertThat(binding.references(room)).isEqualTo(1);
      assertThat(roomKeys(server, room))
          .containsExactly("control:control.room." + room, "realtime:room." + room);
    } finally {
      server.close();
    }
  }

  @Test
  @DisplayName(
      "브리지 연결이 끊겼다 다시 열릴 때 자원 선언이 권한으로 거부돼도 소비 연결 상태는 곧바로 연결로 바뀌고, 권한이 돌아오면 큐가 다시 선언되고 발행 연결"
          + "·방 바인딩 둘이 되돌아온다")
  void connectsWhileDeclarationIsDeniedAndRecoversBindings() throws Exception {
    ConfigurableApplicationContext server = startAsAppUser();
    try {
      String room = createRoom(admin);
      RabbitRoomBinding binding = server.getBean(RabbitRoomBinding.class);
      BridgeConnectionState state = server.getBean(BridgeConnectionState.class);
      BridgeTopology topology = topology(server);
      assertThat(binding.acquire(room)).isEqualTo(BindStatus.CONFIRMED);

      // 설정 권한을 빼면 익스체인지·큐 선언이 거부된다. 자동 선언은 1·2·4·5·5초 다시 해 본 뒤에야 실패를 던진다.
      TestcontainersConfiguration.rabbitCtl(
          "set_permissions", "-p", "/", USER, "^$", OWN_NAMES, OWN_NAMES);
      try {
        long generation = state.generation();
        List<CapturedLogs.Event> disconnected;
        try (CapturedLogs logs = CapturedLogs.of(BridgeConnectionState.class)) {
          TestcontainersConfiguration.rabbitCtl("close_all_user_connections", USER, "test");
          Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> logs.warnings().size() >= 2);
          disconnected = logs.events();
        }
        // 브로커가 닫은 까닭은 응답 코드와 사유 이름만 싣는다.
        assertThat(disconnected)
            .filteredOn(event -> event.message().equals("bridge.disconnected"))
            .extracting(event -> event.keyValues().get("cause"))
            .containsOnly("320 CONNECTION_FORCED");
        // 소비 컨테이너가 곧바로 다시 붙는다. 자동 선언이 그 연결에서 거부되며 다시 해 보는 동안에도 상태는 연결이어야 한다.
        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .until(() -> state.generation() > generation && state.consumeConnected());
        assertThat(queueNames()).doesNotContain(topology.realtimeQueue());
      } finally {
        grant(OWN_NAMES);
      }

      // 권한이 돌아오면 자동 선언의 다음 시도(또는 컨테이너 재시작)가 큐를 선언하고, 미확인 방 재시도가 다시 묶는다. 발행 연결은 유지 스레드의 다시 붙은
      // 뒤 절차가 끝나면 열린다.
      Awaitility.await()
          .atMost(Duration.ofSeconds(30))
          .until(
              () ->
                  state.consumeConnected()
                      && state.publish() == BridgeConnectionState.Publish.CONNECTED
                      && queueNames().contains(topology.realtimeQueue())
                      && binding.confirmed(room)
                      && roomKeys(server, room).size() == 2);
      assertThat(roomKeys(server, room))
          .containsExactly("control:control.room." + room, "realtime:room." + room);
    } finally {
      server.close();
    }
  }

  @Test
  @DisplayName(
      "붙은 뒤 앱 계정 비밀번호가 잠깐 바뀌어 다시 붙기가 인증 실패로 거부돼도, 비밀번호가 돌아오면 소비 셋·발행 연결·방 바인딩이 스스로 돌아오고"
          + " 제어 명령을 다시 받는다")
  void recoversAfterTransientAuthenticationFailure() throws Exception {
    ConfigurableApplicationContext server = startAsAppUser();
    try {
      String room = createRoom(admin);
      RabbitRoomBinding binding = server.getBean(RabbitRoomBinding.class);
      BridgeConnectionState state = server.getBean(BridgeConnectionState.class);
      assertThat(binding.acquire(room)).isEqualTo(BindStatus.CONFIRMED);

      BridgeTopology topology = topology(server);
      CapturedLogs logs = CapturedLogs.of(BridgeLifecycle.class);
      TestcontainersConfiguration.rabbitCtl("change_password", USER, "rotated-password");
      try {
        TestcontainersConfiguration.rabbitCtl("close_all_user_connections", USER, "test");
        // 소비 컨테이너의 복구 간격(5초)과 발행 연결 다시 열기 간격(5초)을 한 번 넘겨, 인증 실패로 다시 붙기가 거부되게 둔다.
        Thread.sleep(7000);
        assertThat(state.consumeConnected()).isFalse();
        assertThat(state.publish()).isEqualTo(BridgeConnectionState.Publish.DISCONNECTED);
      } finally {
        TestcontainersConfiguration.rabbitCtl("change_password", USER, PASSWORD);
      }

      Awaitility.await()
          .atMost(Duration.ofSeconds(30))
          .until(
              () ->
                  state.consumeConnected()
                      && state.publish() == BridgeConnectionState.Publish.CONNECTED
                      && binding.confirmed(room)
                      && roomKeys(server, room).size() == 2
                      && server
                          .getBeansOfType(SimpleMessageListenerContainer.class)
                          .values()
                          .stream()
                          .allMatch(
                              container ->
                                  container.isRunning() && container.getActiveConsumerCount() > 0));
      List<CapturedLogs.Event> restarted;
      try (logs) {
        restarted =
            logs.events().stream()
                .filter(event -> event.message().equals("bridge.consumer.restarted"))
                .toList();
      }
      assertThat(restarted).allMatch(event -> event.level().equals("INFO"));
      assertThat(restarted)
          .extracting(event -> event.keyValues().get("queue"))
          .containsAll(
              List.of(topology.realtimeQueue(), topology.controlQueue(), topology.droppedQueue()));
      CountingCommandHandler handler = server.getBean(CountingCommandHandler.class);
      admin.getBean(ControlPublisher.class).publishRevoke(room, U3);
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !handler.revokes.isEmpty());
    } finally {
      server.close();
    }
  }

  @Test
  @DisplayName("기동 때 앱 계정 비밀번호가 틀리면 소비 컨테이너의 인증 실패로 기동에 실패한다 — 다시 켜기는 기동을 마친 뒤에만 한다")
  void failsStartupOnAuthenticationFailure() {
    assertThatThrownBy(
            () ->
                BridgeServers.start(
                    "spring.rabbitmq.username=" + USER, "spring.rabbitmq.password=wrong-password"))
        .hasStackTraceContaining("ACCESS_REFUSED");
  }
}
