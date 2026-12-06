package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.web.socket.CloseStatus;

/** 연결 끊김 정리 — DISCONNECT·소켓 닫힘마다 끊김 훅 한 번·방마다 release, 해제·끊김 훅 예외. */
class DisconnectIntegrationTest extends RealtimeTestSupport {

  @Autowired
  @Qualifier("clientOutboundChannel")
  MessageChannel clientOutbound;

  /** U2로 접속해 두 방의 알림 목적지를 구독한다. */
  private StompTestClient subscribedToTwoRooms(String first, String second) throws Exception {
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("first", topic(first, "room"));
    u2.subscribeConfirmed("second", topic(second, "room"));
    return u2;
  }

  private void assertDisconnectedOnce(String connectionId, String first, String second)
      throws Exception {
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> lifecycle.count("disconnected") == 1);
    Thread.sleep(QUIET.toMillis());
    assertThat(lifecycle.calls)
        .filteredOn(call -> call.startsWith("disconnected"))
        .singleElement()
        .satisfies(
            call ->
                assertThat(call)
                    .startsWith("disconnected " + connectionId)
                    .contains(first)
                    .contains(second));
    assertThat(binding.released(first)).isEqualTo(1);
    assertThat(binding.released(second)).isEqualTo(1);
    assertThat(registry.connection(connectionId)).isEmpty();
  }

  @Test
  @DisplayName("DISCONNECT 프레임 뒤 소켓이 닫히면 정리 계기가 두 번 와도 끊김 훅은 두 방을 담아 한 번, release는 방마다 한 번이다")
  void cleansUpOnceAfterDisconnectFrame() throws Exception {
    String first = createRoomWithU1U2();
    String second = createRoomWithU1U2();
    StompTestClient u2 = subscribedToTwoRooms(first, second);
    String connectionId = connectionIdOf(U2);

    u2.send("DISCONNECT", Map.of("receipt", "bye"), null);
    u2.awaitReceipt("bye");
    u2.close();

    assertDisconnectedOnce(connectionId, first, second);
  }

  @Test
  @DisplayName("DISCONNECT 없이 소켓만 닫혀도 끊김 훅은 두 방을 담아 한 번, release는 방마다 한 번이다")
  void cleansUpOnceOnSocketClose() throws Exception {
    String first = createRoomWithU1U2();
    String second = createRoomWithU1U2();
    StompTestClient u2 = subscribedToTwoRooms(first, second);
    String connectionId = connectionIdOf(U2);

    u2.close();

    assertDisconnectedOnce(connectionId, first, second);
  }

  @Test
  @DisplayName("해제 훅이 예외를 던져도 로컬 표·release 정리는 끝나고 hook.failed를 한 번 세며 WARN에는 방 ID만 싣는다")
  void survivesReleaseHookFailure() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("room", topic(room, "room"));
    double failedBefore = counter("yris.realtime.hook.failed", "hook", "released");
    lifecycle.onReleased =
        () -> {
          throw new IllegalStateException("presence broken for " + U2);
        };

    try (CapturedLogs logs = CapturedLogs.of(RoomSubscriptions.class)) {
      u2.unsubscribe("room");
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> logs.warnings().size() == 1);

      assertThat(logs.warnings()).containsExactly("room release hook failed roomId=" + room);
      assertThat(logs.fullTexts().getFirst()).doesNotContain(U2.toString());
    }
    assertThat(registry.hasPair(connectionIdOf(U2), room)).isFalse();
    assertThat(binding.released(room)).isEqualTo(1);
    assertThat(counter("yris.realtime.hook.failed", "hook", "released"))
        .isEqualTo(failedBefore + 1);
  }

  @Test
  @DisplayName("끊김 훅이 예외를 던져도 로컬 표·release 정리는 끝나고 hook.failed를 한 번 세며 방마다 WARN(방 ID만)을 남긴다")
  void survivesDisconnectHookFailure() throws Exception {
    String first = createRoomWithU1U2();
    String second = createRoomWithU1U2();
    StompTestClient u2 = subscribedToTwoRooms(first, second);
    String connectionId = connectionIdOf(U2);
    double failedBefore = counter("yris.realtime.hook.failed", "hook", "disconnected");
    lifecycle.onDisconnected =
        () -> {
          throw new IllegalStateException("presence broken for " + U2);
        };

    try (CapturedLogs logs = CapturedLogs.of(RoomSubscriptions.class)) {
      u2.close();
      Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> logs.warnings().size() == 2);

      assertThat(logs.warnings())
          .containsExactlyInAnyOrder(
              "session disconnect hook failed roomId=" + first,
              "session disconnect hook failed roomId=" + second);
      assertThat(String.join("\n", logs.fullTexts())).doesNotContain(U2.toString());
    }
    assertThat(registry.connection(connectionId)).isEmpty();
    assertThat(binding.released(first)).isEqualTo(1);
    assertThat(binding.released(second)).isEqualTo(1);
    assertThat(counter("yris.realtime.hook.failed", "hook", "disconnected"))
        .isEqualTo(failedBefore + 1);
  }

  /** 보내는 receipt(선 위 글)와 돌아올 RECEIPT의 receipt-id(스프링 인코더가 다시 이스케이프한 선 위 글). */
  static Stream<Arguments> disconnectReceipts() {
    return Stream.of(
        Arguments.of("d-1", "d-1"), Arguments.of("d:1", "d\\c1"), Arguments.of("d\\\\1", "d\\\\1"));
  }

  @ParameterizedTest(name = "receipt:{0}")
  @MethodSource("disconnectReceipts")
  @DisplayName(
      "receipt가 붙은 DISCONNECT를 보내면 RECEIPT 뒤 소켓이 닫히고 태스크 연결 수 게이지가 줄어든다 — receipt에 이스케이프 대상 문자(:·\\)가 있어도 같다")
  void closesSocketAfterDisconnectReceipt(String sentReceipt, String receivedReceiptId)
      throws Exception {
    StompTestClient u2 = connected(U2);
    double before = meters.get(RealtimeMetrics.CONNECTIONS).gauge().value();

    u2.send("DISCONNECT", Map.of("receipt", sentReceipt), null);

    u2.awaitReceipt(receivedReceiptId);
    // 닫는 중으로 남은 소켓을 타이머가 닫는 것(5초)과 가르려고 짧게 기다린다.
    assertThat(u2.closeStatus(Duration.ofSeconds(2)).getCode()).isEqualTo(1000);
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> meters.get(RealtimeMetrics.CONNECTIONS).gauge().value() == before - 1);
    assertThat(sockets.openCount()).isZero();
  }

  /** 끝냄 응답을 소켓에 쓰기 전에 버려 RECEIPT·ERROR가 나가지 못하게 한다 — 소켓은 닫는 중으로 남는다. */
  private void dropDisconnectAckOf(String connectionId) {
    outboundHook().onSend =
        message -> {
          MessageHeaders headers = message.getHeaders();
          return SimpMessageHeaderAccessor.getMessageType(headers) == SimpMessageType.DISCONNECT_ACK
                  && connectionId.equals(SimpMessageHeaderAccessor.getSessionId(headers))
              ? null
              : message;
        };
  }

  static Stream<Arguments> stuckDisconnects() {
    return Stream.of(Arguments.of("d-3", 1000), Arguments.of(null, 1011));
  }

  @ParameterizedTest(name = "receipt:{0} → {1}")
  @MethodSource("stuckDisconnects")
  @DisplayName(
      "DISCONNECT의 응답이 나가지 못해 닫는 중으로 남은 소켓은 5초 뒤 타이머가 닫고 태스크 연결 수 게이지가 줄어든다 — receipt가 있으면 1000, 없으면 1011")
  void timerClosesSocketStuckAfterDisconnect(String receipt, int expectedCode) throws Exception {
    StompTestClient u2 = connected(U2);
    String connectionId = connectionIdOf(U2);
    double before = meters.get(RealtimeMetrics.CONNECTIONS).gauge().value();
    dropDisconnectAckOf(connectionId);
    long sent = System.nanoTime();
    u2.send("DISCONNECT", receipt == null ? Map.of() : Map.of("receipt", receipt), null);

    CloseStatus status = u2.closeStatus(Duration.ofSeconds(8));
    long closedAfter = (u2.closedNanos() - sent) / 1_000_000;

    assertThat(u2.count(f -> f.is("RECEIPT") || f.is("ERROR"))).isZero();
    assertThat(status.getCode()).isEqualTo(expectedCode);
    assertThat(closedAfter).isBetween(5_000L, 7_000L);
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> meters.get(RealtimeMetrics.CONNECTIONS).gauge().value() == before - 1);
    assertThat(sockets.openCount()).isZero();
  }

  /** SUBSCRIBE와 DISCONNECT를 보내는 방식. */
  enum Sending {
    ONE_MESSAGE,
    BACK_TO_BACK
  }

  static Stream<Arguments> subscribeThenDisconnect() {
    return Stream.of(
        Arguments.of(Sending.ONE_MESSAGE, false),
        Arguments.of(Sending.BACK_TO_BACK, false),
        Arguments.of(Sending.ONE_MESSAGE, true),
        Arguments.of(Sending.BACK_TO_BACK, true));
  }

  @ParameterizedTest(name = "{0} 방송 부하 {1}")
  @MethodSource("subscribeThenDisconnect")
  @DisplayName(
      "receipt가 붙은 SUBSCRIBE 바로 뒤 receipt가 붙은 DISCONNECT를 보내면 두 RECEIPT를 다 받은 뒤 1000으로 닫힌다"
          + " — 개인 큐·방 채팅을 번갈아 200회, 방송 부하가 있어도 누락 0")
  void closesOnlyAfterBothReceiptsWhenSubscribeReceiptTrails(Sending sending, boolean load)
      throws Exception {
    String room = createRoomWithU1U2();
    AtomicBoolean broadcasting = new AtomicBoolean(load);
    CompletableFuture<Void> broadcaster = CompletableFuture.completedFuture(null);
    if (load) {
      // 다른 연결로 가는 방송이 송신 스레드를 붙잡아, 구독 RECEIPT와 DISCONNECT 응답이 쓰이는 순서를 흔든다.
      StompTestClient u1 = ready(U1);
      u1.subscribeConfirmed("room", topic(room, "room"));
      u1.subscribeConfirmed("chat", topic(room, "chat"));
      broadcaster =
          CompletableFuture.runAsync(
              () -> {
                for (int n = 0; broadcasting.get(); n++) {
                  Object payload = Map.of("n", n);
                  messaging.convertAndSend(topic(room, n % 2 == 0 ? "room" : "chat"), payload);
                  if (n % 5 == 0) {
                    LockSupport.parkNanos(1_000_000);
                  }
                }
              });
    }
    int others = sockets.openCount();
    List<String> misses = new ArrayList<>();
    try {
      for (int i = 0; i < 200; i++) {
        String destination = i % 2 == 0 ? Destinations.USER_ROOM : topic(room, "chat");
        StompTestClient u2 = connected(U2);
        String subscribe =
            "SUBSCRIBE\nid:q-" + i + "\ndestination:" + destination + "\nreceipt:s-" + i + "\n\n\0";
        String disconnect = "DISCONNECT\nreceipt:d-" + i + "\n\n\0";
        if (sending == Sending.ONE_MESSAGE) {
          u2.sendRaw(subscribe + disconnect);
        } else {
          u2.sendRaw(subscribe);
          u2.sendRaw(disconnect);
        }

        Integer code;
        try {
          // 닫는 중으로 남은 소켓을 타이머가 닫는 것(5초)과 가르려고 짧게 기다린다.
          code = u2.closeStatus(Duration.ofSeconds(2)).getCode();
        } catch (TimeoutException e) {
          code = null;
        }
        long subscribeReceipts = u2.count(StompTestClient.receipt("s-" + i));
        long disconnectReceipts = u2.count(StompTestClient.receipt("d-" + i));
        if (code == null || code != 1000 || subscribeReceipts != 1 || disconnectReceipts != 1) {
          misses.add(
              i
                  + " "
                  + destination
                  + " close="
                  + code
                  + " s="
                  + subscribeReceipts
                  + " d="
                  + disconnectReceipts);
        }
        clients.remove(u2);
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.openCount() == others);
      }
    } finally {
      broadcasting.set(false);
      broadcaster.get();
    }

    assertThat(misses).isEmpty();
  }

  @Test
  @DisplayName(
      "구독 RECEIPT가 송신 스레드에서 늦어져 DISCONNECT의 RECEIPT가 먼저 쓰여도, 소켓은 두 RECEIPT를 다 쓴 뒤 1000으로 닫힌다")
  void closesAfterSubscribeReceiptWrittenLate() throws Exception {
    StompTestClient u2 = connected(U2);
    String connectionId = connectionIdOf(U2);
    // 송신 채널의 실행 스레드에서 그 구독 RECEIPT만 붙잡는다 — DISCONNECT 응답은 다른 송신 스레드로 먼저 쓰인다.
    outboundHook().onHandle =
        (message, handler) -> {
          StompHeaderAccessor frame = StompHeaderAccessor.wrap(message);
          if (frame.getCommand() == StompCommand.RECEIPT
              && "s-late".equals(frame.getReceiptId())
              && connectionId.equals(frame.getSessionId())) {
            LockSupport.parkNanos(Duration.ofMillis(300).toNanos());
          }
        };
    try {
      u2.sendRaw(
          "SUBSCRIBE\nid:q\ndestination:"
              + Destinations.USER_ROOM
              + "\nreceipt:s-late\n\n\0DISCONNECT\nreceipt:d-late\n\n\0");

      CloseStatus status = u2.closeStatus(Duration.ofSeconds(2));

      assertThat(status.getCode()).isEqualTo(1000);
      assertThat(u2.frames)
          .filteredOn(frame -> frame.is("RECEIPT"))
          .extracting(frame -> frame.header("receipt-id"))
          .containsExactly("d-late", "s-late");
    } finally {
      outboundHook().reset();
    }
  }

  @Test
  @DisplayName(
      "DISCONNECT 앞에 넘긴 구독 RECEIPT가 끝내 쓰이지 않으면 DISCONNECT의 RECEIPT를 쓴 뒤에도 닫기를 미루고, 5초 뒤 타이머가 1000으로 닫는다")
  void timerClosesWhenEarlierSubscribeReceiptIsNeverWritten() throws Exception {
    StompTestClient u2 = connected(U2);
    String connectionId = connectionIdOf(U2);
    // 구독 RECEIPT는 소켓 표에 넘긴다고 적은 뒤 송신 채널에 들어온다 — 거기서 버려 끝내 쓰이지 않게 한다.
    outboundHook().onSend =
        message -> {
          StompHeaderAccessor frame = StompHeaderAccessor.wrap(message);
          return frame.getCommand() == StompCommand.RECEIPT
                  && "s-lost".equals(frame.getReceiptId())
                  && connectionId.equals(frame.getSessionId())
              ? null
              : message;
        };
    try {
      long sent = System.nanoTime();
      u2.sendRaw(
          "SUBSCRIBE\nid:q\ndestination:"
              + Destinations.USER_ROOM
              + "\nreceipt:s-lost\n\n\0DISCONNECT\nreceipt:d-lost\n\n\0");

      u2.awaitReceipt("d-lost");
      CloseStatus status = u2.closeStatus(Duration.ofSeconds(8));
      long closedAfter = (u2.closedNanos() - sent) / 1_000_000;

      assertThat(u2.count(StompTestClient.receipt("s-lost"))).isZero();
      assertThat(status.getCode()).isEqualTo(1000);
      assertThat(closedAfter).isBetween(5_000L, 7_000L);
    } finally {
      outboundHook().reset();
    }
  }
}
