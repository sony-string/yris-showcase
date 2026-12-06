package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.StompTestClient.receipt;
import static com.yris.cowatch.common.realtime.StompTestClient.roomNotice;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.event.SessionControl;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 수신 순서 — 같은 세션의 프레임은 받은 순서대로 하나씩 처리되고, 앞 프레임의 처리가 어떻게 끝나든 뒤 프레임이 이어서 처리된다.
 *
 * <p>단순 브로커 등록을 막는 경우(등록 직전에 그 구독이 거둬짐)에도 세션의 수신 줄이 멈추지 않는지, 정상 등록 뒤에는 RECEIPT 판단이 다음 프레임보다 먼저 끝나는지
 * 본다.
 */
class ReceiveOrderIntegrationTest extends RealtimeTestSupport {

  @Autowired SessionControl sessionControl;

  private static RoomEndedEnvelope envelope(String roomId) {
    return new RoomEndedEnvelope("e_" + "2".repeat(32), roomId, Instant.now(), "EMPTY_TIMEOUT");
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"kick", "end"})
  @DisplayName("단순 브로커 등록 직전에 그 구독이 거둬져 등록을 막아도 같은 세션의 뒤 SEND·SUBSCRIBE·DISCONNECT가 모두 처리된다")
  void processesLaterFramesAfterBlockedRegistration(String cause) throws Exception {
    String stay = createRoomWithU1U2();
    String gone = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("stay-sync", topic(stay, "sync"));
    afterAccess.onSubscribe(
        topic(gone, "room"),
        "kick".equals(cause)
            ? () -> sessionControl.revoke(gone, U2)
            : () -> control.publishEnd(gone, envelope(gone)));

    u2.subscribe("gone-room", topic(gone, "room"), "r-gone");
    u2.await(roomNotice("kick".equals(cause) ? "you-were-kicked" : "room.ended"));

    u2.sendTo(app(stay, "sync"), "after-send", "{}");
    u2.subscribe("errors", Destinations.USER_ERRORS, "after-subscribe");
    u2.awaitReceipt("after-subscribe");
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> probe.arrivals.stream().anyMatch(a -> "after-send".equals(a.requestId())));
    u2.send("DISCONNECT", Map.of("receipt", "after-disconnect"), null);
    u2.awaitReceipt("after-disconnect");

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> lifecycle.count("disconnected") == 1);
    assertThat(u2.count(receipt("r-gone"))).isZero();
  }

  @Test
  @DisplayName("방 목적지를 구독하자마자 같은 구독 id로 해지하기를 되풀이해도 구독마다 RECEIPT가 오고, 그 뒤 프레임도 처리된다")
  void judgesReceiptBeforeFollowingUnsubscribe() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    // 한 바퀴에 프레임 둘 — 울타리까지 수신 속도 버킷 용량 안에 머문다.
    int rounds = 15;

    for (int i = 0; i < rounds; i++) {
      u2.subscribe("s" + i, topic(room, "room"), "rr-" + i);
      u2.unsubscribe("s" + i);
    }
    u2.subscribe("errors", Destinations.USER_ERRORS, "fence");
    u2.awaitReceipt("fence");

    for (int i = 0; i < rounds; i++) {
      assertThat(u2.count(receipt("rr-" + i))).as("rr-" + i).isEqualTo(1);
    }
    assertThat(registry.hasPair(connectionIdOf(U2), room)).isFalse();
  }
}
