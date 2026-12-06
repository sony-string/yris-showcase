package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.StompTestClient.errorOfType;
import static com.yris.cowatch.common.realtime.StompTestClient.roomNotice;
import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.event.SessionControl;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 제어 집행 — 강퇴 회수(로컬 먼저·멱등·발행 실패 전파), 종료 봉투 방송 뒤 거두기, 원격 명령, 대체 구현 강퇴 입구. */
class ControlIntegrationTest extends RealtimeTestSupport {

  @Autowired SessionControl sessionControl;
  @Autowired ControlCommandHandler handler;

  private static RoomEndedEnvelope envelope(String roomId, String marker) {
    return new RoomEndedEnvelope(
        "e_" + marker.repeat(32), roomId, Instant.parse("2026-09-30T10:00:00Z"), "EMPTY_TIMEOUT");
  }

  /** 방 알림 토픽에 인원 수 이벤트를 보내고 그 연결들이 받는지 본다. */
  private void assertReceives(boolean expected, String roomId, StompTestClient... clients)
      throws Exception {
    String marker = UUID.randomUUID().toString();
    roomEvents.publish(roomId, "room", "room.viewer-count", Map.of("marker", marker));
    if (expected) {
      for (StompTestClient client : clients) {
        client.await(f -> f.is("MESSAGE") && f.body().contains(marker));
      }
      return;
    }
    Thread.sleep(QUIET.toMillis());
    for (StompTestClient client : clients) {
      assertThat(client.count(f -> f.body().contains(marker))).isZero();
    }
  }

  @Test
  @DisplayName(
      "강퇴 회수는 반환 전에 그 사용자의 모든 연결에서 그 방 구독을 거두고 세션마다 you-were-kicked를 한 번 보내며, 다른 방 수신과 연결은 남고 "
          + "그 방 SEND는 not-a-member다")
  void revokesAcrossConnections() throws Exception {
    String other = createRoomWithU1U2();
    StompTestClient a = ready(U2);
    a.subscribeConfirmed("r1", topic(R1, "room"));
    a.subscribeConfirmed("other", topic(other, "room"));
    StompTestClient b = ready(U2);
    b.subscribeConfirmed("r1", topic(R1, "room"));

    sessionControl.revoke(R1, U2);

    assertThat(registry.connectionsInRoom(R1)).isEmpty();
    a.await(roomNotice("you-were-kicked"));
    b.await(roomNotice("you-were-kicked"));
    assertReceives(false, R1, a, b);
    assertReceives(true, other, a);
    assertThat(a.count(roomNotice("you-were-kicked"))).isEqualTo(1);
    assertThat(b.count(roomNotice("you-were-kicked"))).isEqualTo(1);
    assertThat(a.isOpen()).isTrue();
    assertThat(b.isOpen()).isTrue();
    a.sendTo(app(R1, "sync"), "after-kick", "{}");
    a.await(errorOfType("not-a-member"));
  }

  @Test
  @DisplayName("같은 회수를 다시 하면 예외 없이 알림·훅이 더 생기지 않는다")
  void revokeIsIdempotent() throws Exception {
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("r1", topic(R1, "room"));
    sessionControl.revoke(R1, U2);
    u2.await(roomNotice("you-were-kicked"));
    List<String> callsBefore = List.copyOf(lifecycle.calls);

    sessionControl.revoke(R1, U2);

    Thread.sleep(QUIET.toMillis());
    assertThat(u2.count(roomNotice("you-were-kicked"))).isEqualTo(1);
    assertThat(lifecycle.calls).isEqualTo(callsBefore);
  }

  @Test
  @DisplayName("제어 발행이 실패하면 로컬 회수는 끝난 채로 예외가 호출자에게 간다")
  void propagatesPublishFailure() throws Exception {
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("r1", topic(R1, "room"));
    control.mode = RealtimeProbes.SwitchableControlPublisher.Mode.FAIL;

    assertThatThrownBy(() -> sessionControl.revoke(R1, U2))
        .isInstanceOf(IllegalStateException.class);

    assertThat(registry.hasPair(connectionIdOf(U2), R1)).isFalse();
    u2.await(roomNotice("you-were-kicked"));
  }

  @Test
  @DisplayName(
      "종료 명령은 받은 봉투를 방 토픽으로 먼저 보내 구독자 셋이 받게 한 뒤 그 방 구독을 거두고, 다른 방·연결은 남는다. 같은 명령을 다시 집행하면 알림이 없다")
  void endsRoomAfterBroadcast() throws Exception {
    String other = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("r1", topic(R1, "room"));
    u1.subscribeConfirmed("other", topic(other, "room"));
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("r1", topic(R1, "room"));
    StompTestClient u3 = ready(U3);
    u3.subscribeConfirmed("r1", topic(R1, "room"));
    RoomEndedEnvelope ended = envelope(R1, "1");

    control.publishEnd(R1, ended);

    for (StompTestClient client : List.of(u1, u2, u3)) {
      JsonNode event =
          json(client.await(f -> f.is("MESSAGE") && f.body().contains(ended.eventId())).body());
      assertThat(event.get("type").asString()).isEqualTo("room.ended");
      assertThat(client.count(roomNotice("room.ended"))).isZero();
      assertThat(client.isOpen()).isTrue();
    }
    assertThat(registry.connectionsInRoom(R1)).isEmpty();
    assertReceives(false, R1, u1, u2, u3);
    assertReceives(true, other, u1);
    control.publishEnd(R1, ended);
    Thread.sleep(QUIET.toMillis());
    for (StompTestClient client : List.of(u1, u2, u3)) {
      assertThat(client.count(f -> f.body().contains(ended.eventId()))).isEqualTo(1);
    }
  }

  @Test
  @DisplayName("이 서버에 연결이 없는 사용자의 원격 회수 명령은 아무것도 하지 않는다")
  void ignoresRevokeForAbsentUser() throws Exception {
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("r1", topic(R1, "room"));

    handler.revoke(R1, UUID.randomUUID());

    Thread.sleep(QUIET.toMillis());
    assertThat(registry.hasPair(connectionIdOf(U2), R1)).isTrue();
    assertThat(lifecycle.count("released")).isZero();
  }

  @Test
  @DisplayName("다른 서버가 만든 종료 봉투는 eventId·at·사유를 그대로 방송한다")
  void broadcastsRemoteEnvelopeAsIs() throws Exception {
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("r1", topic(R1, "room"));
    RoomEndedEnvelope remote = envelope(R1, "7");

    handler.end(R1, remote);

    JsonNode event =
        json(u2.await(f -> f.is("MESSAGE") && f.body().contains(remote.eventId())).body());
    assertThat(event.get("eventId").asString()).isEqualTo(remote.eventId());
    assertThat(event.get("at").asString()).isEqualTo("2026-09-30T10:00:00Z");
    assertThat(event.get("payload").get("reason").asString()).isEqualTo("EMPTY_TIMEOUT");
  }

  @Test
  @DisplayName("대체 구현 강퇴 입구로 강퇴하면 그 사용자는 you-were-kicked를 받고 연결이 남으며 그 방 구독만 거둬진다")
  void kicksThroughStubEndpoint() throws Exception {
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("r1", topic(R1, "room"));

    assertThat(
            post("/stub/rooms/" + R1 + "/kick", "{\"userId\":\"" + U2 + "\"}", null).statusCode())
        .isEqualTo(200);

    u2.await(roomNotice("you-were-kicked"));
    assertThat(u2.isOpen()).isTrue();
    assertThat(registry.hasPair(connectionIdOf(U2), R1)).isFalse();
  }
}
