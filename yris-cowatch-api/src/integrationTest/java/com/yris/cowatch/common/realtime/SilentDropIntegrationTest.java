package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.exception.CommonErrorCode;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompDecoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.messaging.StompSubProtocolHandler;
import org.springframework.web.socket.messaging.SubProtocolWebSocketHandler;

/**
 * 로그 없이 버리는 프레임 — 구독 id 없는 SUBSCRIBE·UNSUBSCRIBE와, 닫는 중이거나 닫힌 연결에 늦게 온 프레임은 통지·로그 없이 버린다. 둘 다 스프링까지
 * 넘기면 프레임마다 ERROR 로그(헤더 전체, 또는 「해석기 없음」 스택 트레이스)가 남는다.
 */
class SilentDropIntegrationTest extends RealtimeTestSupport {

  private static final int REPEATS = 20;

  /** 수신 속도 초과 플러드의 프레임 수. */
  private static final int FLOOD = 300;

  private static final String UNAUTHENTICATED = CommonErrorCode.UNAUTHENTICATED.slug();

  /** 느린 참여 확인 한 번의 시간. */
  private static final long SLOW_ACCESS_MILLIS = 1000;

  @Autowired
  @Qualifier("subProtocolWebSocketHandler")
  WebSocketHandler webSocketHandler;

  @Nested
  @DisplayName("구독 id 없는 프레임")
  class WithoutSubscriptionId {

    @Test
    @DisplayName(
        "구독 id 없는 UNSUBSCRIBE 5개와 개인 큐 SUBSCRIBE 5개는 통지 없이 버려지고 연결은 유지되며 로그가 없고 destination 버림이 5씩 는다")
    void dropsWithoutNoticeOrLog() throws Exception {
      StompTestClient u1 = ready(U1);
      double before = counter("yris.realtime.frames.dropped", "reason", "destination");
      long framesBefore = u1.count(f -> true);

      try (CapturedLogs logs = CapturedLogs.root()) {
        for (int i = 0; i < 5; i++) {
          u1.sendRaw("UNSUBSCRIBE\n\n\0");
        }
        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .until(
                () ->
                    counter("yris.realtime.frames.dropped", "reason", "destination") == before + 5);
        for (int i = 0; i < 5; i++) {
          u1.sendRaw("SUBSCRIBE\ndestination:" + Destinations.USER_ROOM + "\n\n\0");
        }
        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .until(
                () ->
                    counter("yris.realtime.frames.dropped", "reason", "destination")
                        == before + 10);
        u1.subscribeConfirmed("errors", Destinations.USER_ERRORS);
        Thread.sleep(QUIET.toMillis());

        assertThat(logs.fullTextsExcluding("yris.event")).isEmpty();
      }
      assertThat(u1.isOpen()).isTrue();
      assertThat(u1.count(f -> true)).isEqualTo(framesBefore + 1);
      assertThat(counter("yris.realtime.frames.dropped", "reason", "destination"))
          .isEqualTo(before + 10);
    }
  }

  @Nested
  @DisplayName("닫는 중에 온 프레임")
  class LateFrames {

    @Test
    @DisplayName("수신 속도 초과 플러드로 1008이 되는 동안 이어 보낸 프레임은 20회 모두 ERROR 통지·로그 없이 버려진다")
    void floodClosingLeavesNoLog() throws Exception {
      floodRoundsLeaveNoLog();
    }

    @Test
    @DisplayName(
        "수신 실행기가 1008을 정하는 동안 읽기 스레드가 해석 중이던 늦은 프레임(해석 뒤 2ms 멈춤)도 20회 모두 ERROR 통지·로그 없이 버려진다")
    void lateFrameInDecodeLeavesNoLog() throws Exception {
      StompSubProtocolHandler stomp = stompHandler();
      StompDecoder guarded = (StompDecoder) ReflectionTestUtils.getField(stomp, "stompDecoder");
      assertThat(guarded).isNotNull();
      stomp.setDecoder(new SlowLateDecoder(guarded));
      try {
        floodRoundsLeaveNoLog();
      } finally {
        stomp.setDecoder(guarded);
      }
    }

    @Test
    @DisplayName(
        "닫는 중 표시 없이 닫으면(1011) 한 메시지에 묶여 온 SUBSCRIBE 셋 중 참여 확인 중인 첫째만 끝나고 뒤의 둘은 참여 확인 없이 버려지며, "
            + "닫기는 뒤 프레임을 기다리지 않는다")
    void closeDoesNotWaitForLaterFramesInMessage() throws Exception {
      String room = createRoomWithU1U2();
      StompTestClient client = connected(U3);
      SocketTable.Socket socket = sockets.socket(connectionIdOf(U3)).orElseThrow();
      int callsBefore = rooms.requireMemberCalls.get();
      // 참여 확인마다 1초 걸린 뒤 거절된다(U3은 그 방 참여자가 아니다).
      for (int i = 0; i < 3; i++) {
        rooms.beforeRequireMember.add(roomId -> sleep(SLOW_ACCESS_MILLIS));
      }
      StringBuilder frames = new StringBuilder();
      for (int i = 0; i < 3; i++) {
        frames
            .append("SUBSCRIBE\nid:s")
            .append(i)
            .append("\ndestination:")
            .append(topic(room, "room"))
            .append("\n\n\0");
      }
      client.sendRaw(frames.toString());
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> rooms.requireMemberCalls.get() == callsBefore + 1);
      Thread.sleep(200);

      long started = System.nanoTime();
      socket.session.close(CloseStatus.SERVER_ERROR);
      long took = (System.nanoTime() - started) / 1_000_000;

      assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode())
          .isEqualTo(CloseStatus.SERVER_ERROR.getCode());
      // 첫째의 참여 확인이 끝날 때까지(약 0.8초)는 기존 끊김 정리가 연결 잠금을 기다린다. 뒤 프레임 둘까지 기다리면 2초를 넘는다.
      assertThat(took).isLessThan(1_500);
      Awaitility.await()
          .during(Duration.ofMillis(SLOW_ACCESS_MILLIS + 500))
          .atMost(Duration.ofSeconds(5))
          .until(() -> rooms.requireMemberCalls.get() == callsBefore + 1);
    }

    private void floodRoundsLeaveNoLog() throws Exception {
      try (CapturedLogs logs = CapturedLogs.root()) {
        for (int round = 0; round < REPEATS; round++) {
          StompTestClient flooder = connected(U1);
          flooder.subscribeConfirmed("r1", topic(R1, "sync"));
          for (int i = 0; i < FLOOD; i++) {
            flooder.trySendTo(app(R1, "sync"), "f-" + i, "{}");
          }
          for (int i = 0; i < FLOOD && flooder.trySendTo(app(R1, "sync"), "late-" + i, "{}"); i++) {
            // 1008로 닫히는 동안 이어 보낸다.
          }

          assertThat(flooder.closeStatus(Duration.ofSeconds(5)).getReason())
              .as("round %d", round)
              .isEqualTo("frame-rate-exceeded");
          assertThat(flooder.count(f -> f.is("ERROR"))).as("round %d", round).isZero();
          Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.openCount() == 0);
        }
        Thread.sleep(QUIET.toMillis());

        assertThat(logs.fullTextsExcluding("yris.event")).isEmpty();
      }
    }

    @Test
    @DisplayName(
        "닫는 중 표시 없이 닫힌 소켓에서 스프링 닫힘 정리가 늦는 창(끊김 훅 300ms)에 이어 보낸 프레임은 20회 모두 ERROR 통지·로그 없이 버려진다")
    void closeWindowLeavesNoLog() throws Exception {
      lifecycle.onDisconnected = () -> sleep(300);
      try (CapturedLogs logs = CapturedLogs.root()) {
        for (int round = 0; round < REPEATS; round++) {
          StompTestClient client = connected(U1);
          client.subscribeConfirmed("r1", topic(R1, "sync"));
          SocketTable.Socket socket = sockets.socket(connectionIdOf(U1)).orElseThrow();
          Thread sender =
              Thread.ofPlatform()
                  .start(
                      () -> {
                        // 하트비트는 수신 한도를 거치지 않아 쉼 없이 보내면 수신 실행기에 수십만 개가 쌓여 뒤 테스트까지 늦춘다.
                        for (int i = 0; i < 2_000 && client.isOpen(); i++) {
                          try {
                            client.sendRaw("\n");
                          } catch (Exception e) {
                            return;
                          }
                          LockSupport.parkNanos(1_000_000);
                        }
                      });
          Thread.sleep(20);

          socket.session.close(CloseStatus.SERVER_ERROR);

          assertThat(client.closeStatus(Duration.ofSeconds(5)).getCode())
              .as("round %d", round)
              .isEqualTo(CloseStatus.SERVER_ERROR.getCode());
          sender.join(TimeUnit.SECONDS.toMillis(5));
          Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.openCount() == 0);
          assertThat(client.count(f -> f.is("ERROR"))).as("round %d", round).isZero();
        }
        Thread.sleep(QUIET.toMillis());

        assertThat(logs.fullTextsExcluding("yris.event")).isEmpty();
      }
    }

    @Test
    @DisplayName("토큰 없는 CONNECT를 500개 이어 보내도 거부 ERROR·거부 지표 하나 뒤 닫히고 로그가 없다 — 10회")
    void rejectedConnectFloodLeavesNoLog() throws Exception {
      try (CapturedLogs logs = CapturedLogs.root()) {
        for (int round = 0; round < 10; round++) {
          double rejected = counter("yris.realtime.connect", "result", UNAUTHENTICATED);
          StompTestClient client = open();
          for (int i = 0; i < 500; i++) {
            try {
              client.sendConnect(null, "10000,10000", null);
            } catch (Exception e) {
              break;
            }
          }

          client.closeStatus(Duration.ofSeconds(5));
          Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> sockets.openCount() == 0);
          assertThat(client.count(f -> f.is("ERROR"))).as("round %d", round).isEqualTo(1);
          assertThat(counter("yris.realtime.connect", "result", UNAUTHENTICATED))
              .as("round %d", round)
              .isEqualTo(rejected + 1);
        }
        Thread.sleep(QUIET.toMillis());

        assertThat(logs.fullTextsExcluding("yris.event")).isEmpty();
      }
    }
  }

  /**
   * 늦은 프레임(요청 id가 late-로 시작)을 해석한 뒤 2ms 멈추는 해석기 — 스프링이 해석기를 꺼낸 뒤 세션 정보를 다시 꺼내기까지, 읽기 스레드가 그 사이에 머무는
   * 틈을 넓힌다. 수신 순서를 지키는 채널이라 1008 판정과 닫기는 그동안 다른 스레드에서 난다.
   */
  private static final class SlowLateDecoder extends StompDecoder {

    private static final long PAUSE_NANOS = TimeUnit.MILLISECONDS.toNanos(2);

    private final StompDecoder target;

    SlowLateDecoder(StompDecoder target) {
      this.target = target;
    }

    @Override
    public List<Message<byte[]>> decode(
        ByteBuffer buffer, @Nullable MultiValueMap<String, String> partialMessageHeaders) {
      boolean late =
          StandardCharsets.ISO_8859_1
              .decode(buffer.duplicate())
              .toString()
              .contains("x-request-id:late-");
      List<Message<byte[]>> messages = target.decode(buffer, partialMessageHeaders);
      if (late) {
        LockSupport.parkNanos(PAUSE_NANOS);
      }
      return messages;
    }
  }

  private StompSubProtocolHandler stompHandler() {
    SubProtocolWebSocketHandler sub =
        (SubProtocolWebSocketHandler) WebSocketHandlerDecorator.unwrap(webSocketHandler);
    return sub.getProtocolHandlers().stream()
        .filter(StompSubProtocolHandler.class::isInstance)
        .map(StompSubProtocolHandler.class::cast)
        .findFirst()
        .orElseThrow();
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
