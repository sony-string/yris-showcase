package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.StompTestClient.errorOfType;
import static com.yris.cowatch.common.realtime.StompTestClient.roomNotice;
import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.RoomCloseDrain;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.service.RoomEndedListener;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.Counter;
import java.time.Duration;
import java.util.Map;
import java.util.function.Predicate;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** 방 종료 알림 — 실제 연결에서 방 토픽 room.ended를 받은 뒤 그 방 구독만 거둬지고 연결은 남는다. */
class RoomCloseNoticeIntegrationTest extends RealtimeTestSupport {

  @Autowired RoomLifecycle roomLifecycle;
  @Autowired RoomCloseDrain roomClose;
  @Autowired LocalSessionAudit localAudit;

  private static Predicate<StompTestClient.Frame> endedOnTopic(String roomId) {
    return f ->
        f.is("MESSAGE")
            && topic(roomId, "room").equals(f.header("destination"))
            && f.body().contains("\"type\":\"room.ended\"");
  }

  private void awaitClosed() {
    assertThat(roomClose.awaitIdle(Duration.ofSeconds(10))).isTrue();
  }

  private double counter(String name) {
    Counter counter = meters.find(name).counter();
    return counter == null ? 0 : counter.count();
  }

  @Test
  @DisplayName(
      "빈 방 종료는 방 토픽 room.ended(사유 EMPTY_TIMEOUT, eventId e_와 32자)를 보낸 뒤 그 방 구독을 거두고, 연결은 남으며 그 방 SEND는 not-a-member다")
  void noticeThenDetach() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", topic(room, "room"));
    String connection = connectionIdOf(U1);

    roomLifecycle.end(room, "EMPTY_TIMEOUT");

    JsonNode notice = json(u1.await(endedOnTopic(room)).body());
    assertThat(notice.get("roomId").asString()).isEqualTo(room);
    assertThat(notice.get("eventId").asString()).matches("e_[0-9a-f]{32}");
    assertThat(notice.get("payload").get("reason").asString()).isEqualTo("EMPTY_TIMEOUT");
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> !registry.hasPair(connection, room));
    assertThat(u1.isOpen()).isTrue();
    u1.sendTo(app(room, "sync"), "after-end", "{}");
    u1.await(errorOfType("not-a-member"));
    assertThat(u1.count(endedOnTopic(room))).isEqualTo(1);
  }

  @Test
  @DisplayName("끝난 방에 끝내기를 다시 부르면 종료 명령은 다시 나가지만, 구독이 이미 거둬져 클라이언트는 알림을 더 받지 않는다")
  void repeatedEndReachesNoClient() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", topic(room, "room"));
    String connection = connectionIdOf(U1);
    roomLifecycle.end(room, "EMPTY_TIMEOUT");
    u1.await(endedOnTopic(room));
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> !registry.hasPair(connection, room));
    awaitClosed();

    roomLifecycle.end(room, "EMPTY_TIMEOUT");
    awaitClosed();
    Thread.sleep(QUIET.toMillis());

    assertThat(control.published).containsExactly("end " + room, "end " + room);
    assertThat(u1.count(endedOnTopic(room))).isEqualTo(1);
    assertThat(u1.count(roomNotice("room.ended"))).isZero();
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("한 연결이 두 방을 구독하면 끝난 방만 거두고 다른 방 수신은 이어진다")
  void keepsOtherRoom() throws Exception {
    String ending = createRoomWithU1U2();
    String staying = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("ending", topic(ending, "room"));
    u1.subscribeConfirmed("staying", topic(staying, "room"));
    String connection = connectionIdOf(U1);

    roomLifecycle.end(ending, "EMPTY_TIMEOUT");
    u1.await(endedOnTopic(ending));
    awaitClosed();

    assertThat(registry.hasPair(connection, ending)).isFalse();
    assertThat(registry.hasPair(connection, staying)).isTrue();
    roomEvents.publish(staying, "room", "probe.still-here", Map.of("n", 1));
    u1.await(f -> f.is("MESSAGE") && f.body().contains("probe.still-here"));
  }

  @Test
  @DisplayName(
      "종료 명령 발행이 실패하면 ERROR와 publish.failed를 남기고 키는 지우며, 감사가 그 방 구독을 거두고 개인 큐로 room.ended(사유 null)를 보낸다")
  void auditRecoversFailedPublish() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", topic(room, "room"));
    String connection = connectionIdOf(U1);
    seedPresenceKeys(room);
    control.mode = RealtimeProbes.SwitchableControlPublisher.Mode.FAIL;
    double before = counter("yris.presence.room-ended.publish.failed");

    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      roomLifecycle.end(room, "EMPTY_TIMEOUT");
      awaitClosed();

      assertThat(logs.errors()).containsExactly("room.close.publish.failed");
    }
    assertThat(counter("yris.presence.room-ended.publish.failed")).isEqualTo(before + 1);
    assertThat(redis.hasKey(users(room))).isFalse();
    assertThat(redis.opsForSet().isMember(PresenceRedisKeys.ROOMS, room)).isFalse();
    assertThat(registry.hasPair(connection, room)).isTrue();

    localAudit.runNow();

    JsonNode notice = json(u1.await(roomNotice("room.ended")).body());
    assertThat(notice.get("roomId").asString()).isEqualTo(room);
    assertThat(notice.get("payload").get("reason").isNull()).isTrue();
    assertThat(registry.hasPair(connection, room)).isFalse();
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("대체 구현 초기화는 R1 구독자에게 room.ended(사유 RESET)를 보낸 뒤 거두고, 초기화 뒤 R1을 다시 구독하면 늦은 청소 없이 남는다")
  void resetNoticesThenRoomComesBack() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("r1", topic(R1, "room"));
    String connection = connectionIdOf(U1);

    assertThat(post("/stub/reset", "", null).statusCode()).isEqualTo(200);

    JsonNode notice = json(u1.await(endedOnTopic(R1)).body());
    assertThat(notice.get("payload").get("reason").asString()).isEqualTo("RESET");
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !registry.hasPair(connection, R1));

    u1.subscribeConfirmed("r1-again", topic(R1, "room"));
    seedPresenceKeys(R1);
    awaitClosed();
    Thread.sleep(QUIET.toMillis());

    assertThat(registry.hasPair(connection, R1)).isTrue();
    assertThat(u1.count(endedOnTopic(R1))).isEqualTo(1);
    assertThat(redis.hasKey(users(R1))).isTrue();
    assertThat(redis.opsForSet().isMember(PresenceRedisKeys.ROOMS, R1)).isTrue();
  }

  private static String users(String roomId) {
    return "cowatch:presence:room:" + roomId + ":users";
  }

  /** 접속 상태 키를 직접 둔다 — 이 테스트 컨텍스트는 접속 상태 훅 자리에 세는 대역을 둔다. */
  private void seedPresenceKeys(String roomId) {
    redis.opsForHash().put(users(roomId), U1.toString(), "1");
    redis.opsForSet().add(PresenceRedisKeys.ROOMS, roomId);
  }
}
