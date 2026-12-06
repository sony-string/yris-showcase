package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.StompTestClient.errorOfType;
import static com.yris.cowatch.common.realtime.StompTestClient.receipt;
import static com.yris.cowatch.common.realtime.StompTestClient.roomNotice;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.event.SessionControl;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/**
 * 구독 처리와 강퇴·종료·끊김이 겹치는 순간 — 참여 재확인, 단순 브로커 등록 직전·해지 직전, 바인딩 대기 중 끊김, 거두기와 UNSUBSCRIBE 동시.
 *
 * <p>겹침은 관측 자리의 한 번짜리 동작(참여 검사 앞·목적지 판정 뒤·바인딩·브로커 해지 앞)으로 만든다.
 */
class SubscribeRaceIntegrationTest extends RealtimeTestSupport {

  @Autowired RoomLifecycle roomLifecycle;
  @Autowired SessionControl sessionControl;
  @Autowired LocalSessionAudit localAudit;

  private static String kickedKey(String roomId) {
    return "cowatch:room:room:" + roomId + ":kicked";
  }

  private static RoomEndedEnvelope endedEnvelope(String roomId, String marker) {
    return new RoomEndedEnvelope("e_" + marker.repeat(32), roomId, Instant.now(), "EMPTY_TIMEOUT");
  }

  /** 방 알림 토픽에 인원 수 이벤트를 보내고 그 연결이 받지 않는지 본다. */
  private void assertNoLongerReceives(StompTestClient client, String roomId) throws Exception {
    roomEvents.publish(roomId, "room", "room.viewer-count", Map.of("count", 7));
    Thread.sleep(QUIET.toMillis());
    assertThat(client.messages(topic(roomId, "room"))).noneMatch(body -> body.contains("viewer"));
  }

  @Test
  @DisplayName(
      "첫 참여 검사를 통과한 뒤 강퇴되면 재확인에서 되돌리고(짝 0·해제 훅 1·release 1) kicked로 통지하며 RECEIPT 없이 연결을 남긴다")
  void rollsBackWhenKickedDuringSubscribe() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    rooms.beforeRequireMember.add(roomId -> {});
    rooms.beforeRequireMember.add(roomId -> redis.opsForSet().add(kickedKey(room), U2.toString()));

    u2.subscribe("room", topic(room, "room"), "r-1");

    u2.await(errorOfType("kicked"));
    assertThat(rooms.beforeRequireMember).isEmpty();
    Thread.sleep(QUIET.toMillis());
    assertThat(registry.hasPair(connectionIdOf(U2), room)).isFalse();
    assertThat(lifecycle.count("released")).isEqualTo(1);
    assertThat(binding.released(room)).isEqualTo(1);
    assertThat(u2.count(receipt("r-1"))).isZero();
    assertThat(u2.isOpen()).isTrue();
  }

  @Test
  @DisplayName("구독 처리 중 방이 끝나면 재확인에서 되돌리고 그 세션 개인 큐에 사유 없는 room.ended를 보내며 RECEIPT 없이 연결을 남긴다")
  void notifiesEndedDuringSubscribe() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    rooms.beforeRequireMember.add(roomId -> {});
    rooms.beforeRequireMember.add(roomId -> roomLifecycle.end(room, "EMPTY_TIMEOUT"));

    u2.subscribe("room", topic(room, "room"), "r-1");

    JsonNode ended = json(u2.await(roomNotice("room.ended")).body());
    assertThat(rooms.beforeRequireMember).isEmpty();
    assertThat(ended.get("roomId").asString()).isEqualTo(room);
    assertThat(ended.get("payload").get("reason").isNull()).isTrue();
    Thread.sleep(QUIET.toMillis());
    assertThat(u2.count(receipt("r-1"))).isZero();
    assertThat(u2.isOpen()).isTrue();
  }

  @Test
  @DisplayName("구독이 판정을 통과한 뒤 단순 브로커 등록 전에 종료 명령이 오면 그 세션 개인 큐로 받은 봉투를 한 번 보내고 등록하지 않는다")
  void deliversEndToUnregisteredSubscriber() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    RoomEndedEnvelope envelope = endedEnvelope(room, "2");
    afterAccess.onSubscribe(topic(room, "room"), () -> control.publishEnd(room, envelope));

    u2.subscribe("room", topic(room, "room"), "r-3");

    JsonNode ended = json(u2.await(roomNotice("room.ended")).body());
    assertThat(afterAccess.steps).isEmpty();
    assertThat(ended.get("eventId").asString()).isEqualTo(envelope.eventId());
    assertThat(ended.get("payload").get("reason").asString()).isEqualTo("EMPTY_TIMEOUT");
    Thread.sleep(QUIET.toMillis());
    assertThat(u2.count(roomNotice("room.ended"))).isEqualTo(1);
    assertThat(u2.count(receipt("r-3"))).isZero();
    assertThat(brokerSubscribers(topic(room, "room"))).doesNotContainKey(connectionIdOf(U2));
    assertThat(u2.isOpen()).isTrue();
  }

  @Test
  @DisplayName("방 알림 목적지 등록이 확인된 세션의 chat 구독이 등록 전에 종료되면 방 토픽으로만 한 번 받고 개인 큐로는 받지 않는다")
  void deliversEndOnceToConfirmedRoomSubscriber() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", topic(room, "room"));
    RoomEndedEnvelope envelope = endedEnvelope(room, "3");
    afterAccess.onSubscribe(topic(room, "chat"), () -> control.publishEnd(room, envelope));

    u1.subscribe("chat", topic(room, "chat"), "r-4");

    u1.await(f -> f.is("MESSAGE") && topic(room, "room").equals(f.header("destination")));
    assertThat(afterAccess.steps).isEmpty();
    Thread.sleep(QUIET.toMillis());
    assertThat(u1.messages(topic(room, "room")))
        .filteredOn(body -> body.contains(envelope.eventId()))
        .hasSize(1);
    assertThat(u1.count(roomNotice("room.ended"))).isZero();
    assertThat(u1.count(receipt("r-4"))).isZero();
  }

  @Test
  @DisplayName("방 알림 목적지의 단순 브로커 등록 확인이 종료 방송 뒤·거두기 전에 끝나면 방 토픽으로는 못 받으니 개인 큐로 한 번 받는다")
  void deliversEndToSubscriberConfirmedAfterBroadcast() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", topic(room, "room"));
    StompTestClient u2 = ready(U2);
    RoomEndedEnvelope envelope = endedEnvelope(room, "4");
    // U2 구독의 단순 브로커 등록 직전(U2 연결 잠금 안)에 종료를 시작하고, U1이 방 토픽으로 종료를 받은 뒤에야 등록을 잇는다 — 등록 확인이
    // 방송 뒤에 끝나고, 종료의 U2 거두기는 잠금에 막혀 그 뒤에 온다.
    brokerStage.onBrokerSubscribe(
        topic(room, "room"),
        () -> {
          new Thread(() -> control.publishEnd(room, envelope), "ender").start();
          try {
            u1.await(
                f ->
                    f.is("MESSAGE")
                        && topic(room, "room").equals(f.header("destination"))
                        && f.body().contains(envelope.eventId()));
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
        });

    u2.subscribe("room", topic(room, "room"), "r-8");

    JsonNode ended = json(u2.await(roomNotice("room.ended")).body());
    assertThat(ended.get("eventId").asString()).isEqualTo(envelope.eventId());
    Thread.sleep(QUIET.toMillis());
    assertThat(u2.count(roomNotice("room.ended"))).isEqualTo(1);
    assertThat(u2.messages(topic(room, "room")))
        .noneMatch(body -> body.contains(envelope.eventId()));
    assertThat(u1.count(roomNotice("room.ended"))).isZero();
    assertThat(registry.hasPair(connectionIdOf(U2), room)).isFalse();
    assertThat(u2.isOpen()).isTrue();
  }

  @Test
  @DisplayName(
      "판정을 통과한 구독이 단순 브로커 등록 직전에 거둬지면 등록하지 않고, you-were-kicked 한 번 뒤 그 방 방송을 받지 않으며 RECEIPT도 없다")
  void skipsRegistrationAfterRevoke() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    afterAccess.onSubscribe(topic(room, "room"), () -> sessionControl.revoke(room, U2));

    u2.subscribe("room", topic(room, "room"), "r-1");

    u2.await(roomNotice("you-were-kicked"));
    assertThat(afterAccess.steps).isEmpty();
    assertNoLongerReceives(u2, room);
    assertThat(u2.count(roomNotice("you-were-kicked"))).isEqualTo(1);
    assertThat(u2.count(receipt("r-1"))).isZero();
    assertThat(brokerSubscribers(topic(room, "room"))).doesNotContainKey(connectionIdOf(U2));
  }

  @Test
  @DisplayName(
      "거두기가 로컬 표에서 짝을 뺀 뒤 단순 브로커 해지 전에 멈춰 있는 동안 등록이 오면, 등록은 로컬 표에 없음을 보고 하지 않고 "
          + "감사 한 주기 뒤에도 브로커에 그 구독이 없다")
  void keepsBrokerCleanWhenRevokeStallsBeforeUnregister() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    CountDownLatch pairRemoved = new CountDownLatch(1);
    delayedBroker.beforeUnregister =
        () -> {
          pairRemoved.countDown();
          sleep(Duration.ofMillis(500));
        };
    try (ExecutorService revoker = Executors.newSingleThreadExecutor()) {
      afterAccess.onSubscribe(
          topic(room, "room"),
          () -> {
            revoker.submit(() -> sessionControl.revoke(room, U2));
            await(pairRemoved);
          });

      u2.subscribe("room", topic(room, "room"), "r-1");

      u2.await(roomNotice("you-were-kicked"));
    }
    assertThat(afterAccess.steps).isEmpty();
    assertThat(pairRemoved.getCount()).isZero();
    assertNoLongerReceives(u2, room);
    assertThat(u2.count(roomNotice("you-were-kicked"))).isEqualTo(1);
    assertThat(u2.count(receipt("r-1"))).isZero();
    // 감사 한 주기를 이 스레드에서 끝까지 돌린다 — runNow는 예약만 하고 돌아와, 느린 러너에서는 주기를 보지 못한 채 통과했다.
    localAudit.runOnce();
    Thread.sleep(QUIET.toMillis());
    assertThat(brokerSubscribers(topic(room, "room"))).doesNotContainKey(connectionIdOf(U2));
  }

  @Test
  @DisplayName("바인딩을 기다리는 동안 소켓이 닫히면 구독 훅과 끊김 훅의 방이 짝을 이루고, 묶기·풀기 횟수가 같으며, 브로커에 그 세션 구독이 없다")
  void pairsHooksWhenSocketClosesDuringBinding() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    String connectionId = connectionIdOf(U2);
    binding.onAcquire.add(
        () -> {
          u2.close();
          sleep(Duration.ofMillis(300));
          return BindStatus.CONFIRMED;
        });

    u2.subscribe("room", topic(room, "room"), "r-1");

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> registry.connection(connectionId).isEmpty());
    assertThat(binding.onAcquire).isEmpty();
    Thread.sleep(QUIET.toMillis());
    long subscribed = lifecycle.count("subscribed " + connectionId + " " + room);
    long disconnectedWithRoom =
        lifecycle.calls.stream()
            .filter(c -> c.startsWith("disconnected " + connectionId) && c.contains(room))
            .count();
    assertThat(disconnectedWithRoom).isEqualTo(subscribed);
    assertThat(binding.released(room)).isEqualTo(binding.acquired(room));
    assertThat(brokerSubscribers(topic(room, "room"))).doesNotContainKey(connectionId);
  }

  @Test
  @DisplayName(
      "거두기와 같은 연결의 마지막 목적지 UNSUBSCRIBE를 동시에 100번 — 매번 해제 훅·release는 한 번이고"
          + " you-were-kicked는 거두기가 먼저 뺐을 때만 오며, 두 갈래가 모두 나온다")
  void releasesOnceWhenRevokeRacesUnsubscribe() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    String u2Id = connectionIdOf(U2);
    int rounds = 100;
    try (ExecutorService revoker =
        Executors.newSingleThreadExecutor(r -> new Thread(r, "revoke-race"))) {
      for (int i = 0; i < rounds; i++) {
        u2.subscribeConfirmed("room-" + i, topic(room, "room"));
        int expected = i + 1;
        // 거두기는 메모리 안 직접 호출이라 그대로 두면 거의 매번 먼저 짝을 뺀다 — 홀수 바퀴는 UNSUBSCRIBE가 짝을 뺀 뒤에 거두게 해 다른 갈래를 반드시
        // 돈다.
        boolean unsubscribeFirst = i % 2 == 1;
        CountDownLatch start = new CountDownLatch(1);
        Future<?> revoke =
            revoker.submit(
                () -> {
                  await(start);
                  if (unsubscribeFirst) {
                    Awaitility.await()
                        .atMost(Duration.ofSeconds(5))
                        .until(() -> !registry.hasPair(u2Id, room));
                  }
                  sessionControl.revoke(room, U2);
                });
        start.countDown();
        u2.unsubscribe("room-" + i);
        revoke.get(5, TimeUnit.SECONDS);
        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .until(() -> lifecycle.count("released") >= expected);
        // 한 바퀴에 프레임 둘 — 수신 속도 한도 안에 머물게 쉰다.
        Thread.sleep(100);
      }
    }
    long revokeFirst =
        lifecycle.releaseThreads.stream().filter(name -> name.equals("revoke-race")).count();
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> u2.count(roomNotice("you-were-kicked")) >= revokeFirst);
    Thread.sleep(QUIET.toMillis());
    assertThat(lifecycle.count("released")).isEqualTo(rounds);
    assertThat(binding.released(room)).isEqualTo(rounds);
    assertThat(u2.count(roomNotice("you-were-kicked"))).isEqualTo(revokeFirst);
    assertThat(revokeFirst).isPositive().isLessThanOrEqualTo(rounds / 2);
  }

  private static void sleep(Duration duration) {
    try {
      Thread.sleep(duration.toMillis());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void await(CountDownLatch latch) {
    try {
      assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
