package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.StompTestClient.errorOfType;
import static com.yris.cowatch.common.realtime.StompTestClient.receipt;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import tools.jackson.databind.JsonNode;

/**
 * 구독 처리 중 순간 장애 — 되돌림·재시도 대기·재투입과, 대기 중에 온 UNSUBSCRIBE·SEND·같은 id SUBSCRIBE·강퇴·끊김, 대기 상한, 순간 장애가 아닌
 * 예외와 종료 중 거부.
 */
class SubscribeRetryIntegrationTest extends RealtimeTestSupport {

  /** 재투입 처리 여유 — 예약 시각 뒤 타이머·실행기·채널을 거쳐 참여 검사에 닿기까지. */
  // 지연 뒤 되돌림·예약·재투입·인터셉터 사슬이 더해진다 — 느린 러너에서도 넘지 않게 여유를 둔다(하한은 그대로 결정적이다).
  private static final long OVERHEAD_MILLIS = 250;

  private double pending() {
    return meters.get("yris.realtime.subscribe.retry.pending").gauge().value();
  }

  private static void pause(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static long millisBetween(List<Long> nanos, int from, int to) {
    return (nanos.get(to) - nanos.get(from)) / 1_000_000;
  }

  private void failOnce() {
    rooms.beforeRequireMember.add(
        roomId -> {
          throw new QueryTimeoutException("redis timeout");
        });
  }

  /** 첫 시도가 실패해 재시도 대기가 걸릴 때까지 기다린다. */
  private void awaitWaiting() {
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .pollInterval(Duration.ofMillis(10))
        .until(() -> pending() == 1);
  }

  @Test
  @DisplayName(
      "참여 검사가 두 번 시간 초과면 첫 시도는 통지·RECEIPT 없이 기다리고(다른 방 수신 유지), 0.4~0.6초 뒤 1차 재시도가 실패하며 "
          + "2차 재시도에서 등록해 RECEIPT를 보낸다")
  void retriesTransientFailures() throws Exception {
    String other = createRoomWithU1U2();
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("other", topic(other, "room"));
    List<Long> attempts = new CopyOnWriteArrayList<>();
    for (int i = 0; i < 2; i++) {
      rooms.beforeRequireMember.add(
          roomId -> {
            attempts.add(System.nanoTime());
            throw new QueryTimeoutException("redis timeout");
          });
    }
    rooms.beforeRequireMember.add(roomId -> attempts.add(System.nanoTime()));

    u2.subscribe("room", topic(room, "room"), "r-2");

    awaitWaiting();
    assertThat(attempts).hasSize(1);
    assertThat(u2.count(receipt("r-2"))).isZero();
    roomEvents.publish(other, "room", "room.viewer-count", Map.of("count", 2));
    u2.await(f -> f.is("MESSAGE") && topic(other, "room").equals(f.header("destination")));
    u2.awaitReceipt("r-2");
    assertThat(attempts).hasSize(3);
    assertThat(millisBetween(attempts, 0, 1)).isBetween(400L, 600L + OVERHEAD_MILLIS);
    assertThat(millisBetween(attempts, 1, 2)).isBetween(800L, 1200L + OVERHEAD_MILLIS);
    assertThat(
            u2.count(
                f -> f.is("MESSAGE") && Destinations.USER_ERRORS.equals(f.header("destination"))))
        .isZero();
    assertThat(u2.isOpen()).isTrue();
  }

  @Test
  @DisplayName("구독 훅이 한 번 Redis 연결 실패면 되돌린 뒤(짝 0·해제 훅 1·release 1) 재시도에서 훅이 성공해 RECEIPT를 보낸다")
  void retriesAfterSubscribeHookFailure() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    lifecycle.onSubscribed.add(
        () -> {
          throw new RedisConnectionFailureException("redis down");
        });

    u2.subscribe("room", topic(room, "room"), "r-1");

    u2.awaitReceipt("r-1");
    assertThat(lifecycle.count("subscribed")).isEqualTo(2);
    assertThat(lifecycle.count("released")).isEqualTo(1);
    assertThat(binding.acquired(room)).isEqualTo(2);
    assertThat(binding.released(room)).isEqualTo(1);
    assertThat(registry.hasPair(connectionIdOf(U2), room)).isTrue();
  }

  @Test
  @DisplayName("참여 재확인만 한 번 시간 초과여도 같은 되돌림 뒤 재시도에서 등록해 RECEIPT를 보낸다")
  void retriesAfterRecheckTimeout() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    rooms.beforeRequireMember.add(roomId -> {});
    failOnce();

    u2.subscribe("room", topic(room, "room"), "r-1");

    u2.awaitReceipt("r-1");
    assertThat(lifecycle.count("released")).isEqualTo(1);
    assertThat(binding.released(room)).isEqualTo(1);
    assertThat(binding.acquired(room)).isEqualTo(2);
    assertThat(registry.hasPair(connectionIdOf(U2), room)).isTrue();
  }

  @Test
  @DisplayName("재시도를 기다리는 동안 같은 구독 id를 UNSUBSCRIBE 하면 대기가 취소되어 다시 시도하지 않는다")
  void cancelsWaitOnUnsubscribe() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    failOnce();
    u2.subscribe("room", topic(room, "room"), "r-1");
    awaitWaiting();

    u2.unsubscribe("room");

    Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> pending() == 0);
    Thread.sleep(1200);
    assertThat(rooms.requireMemberCalls.get()).isEqualTo(1);
    assertThat(pending()).isZero();
    assertThat(u2.count(receipt("r-1"))).isZero();
  }

  /** 재투입이 한창일 때 UNSUBSCRIBE가 끼어든 뒤의 모양 — 묶기·풀기·훅이 한 번씩이고 로컬 표·브로커에 남지 않는다. */
  private void assertCleanAfterRetryUnsubscribe(String room, String connectionId) throws Exception {
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> lifecycle.count("released") == 1);
    Thread.sleep(QUIET.toMillis());
    assertThat(binding.acquired(room)).isEqualTo(1);
    assertThat(binding.released(room)).isEqualTo(1);
    assertThat(lifecycle.count("subscribed")).isEqualTo(1);
    assertThat(lifecycle.count("released")).isEqualTo(1);
    assertThat(registry.hasPair(connectionId, room)).isFalse();
    assertThat(brokerSubscribers(topic(room, "room"))).doesNotContainKey(connectionId);
  }

  @Test
  @DisplayName(
      "재투입이 잠금 안에서 표시를 확인한 직후 같은 구독 id UNSUBSCRIBE가 오면 재투입을 마친 뒤 돌아 묶기·풀기·훅이 한 번씩이고 아무것도 남지 않는다")
  void unsubscribeRightAfterTokenCheck() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    String connectionId = connectionIdOf(U2);
    failOnce();
    rooms.beforeRequireMember.add(
        roomId -> {
          sendQuietly(u2, "room");
          pause(300);
        });

    u2.subscribe("room", topic(room, "room"), "r-1");

    assertCleanAfterRetryUnsubscribe(room, connectionId);
  }

  @Test
  @DisplayName("재투입이 로컬 표에 등록한 직후 같은 구독 id UNSUBSCRIBE가 와도 묶기·풀기·훅이 한 번씩이고 아무것도 남지 않는다")
  void unsubscribeRightAfterRegistration() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    String connectionId = connectionIdOf(U2);
    failOnce();
    binding.onAcquire.add(
        () -> {
          sendQuietly(u2, "room");
          pause(300);
          return BindStatus.CONFIRMED;
        });

    u2.subscribe("room", topic(room, "room"), "r-1");

    assertCleanAfterRetryUnsubscribe(room, connectionId);
  }

  private static void sendQuietly(StompTestClient client, String subscriptionId) {
    try {
      client.unsubscribe(subscriptionId);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  @DisplayName("재시도를 기다리는 동안 소켓이 닫히면 다시 시도하지 않고 훅도 부르지 않는다")
  void cancelsWaitOnClose() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    failOnce();
    u2.subscribe("room", topic(room, "room"), "r-1");
    awaitWaiting();

    u2.close();

    Awaitility.await().atMost(Duration.ofSeconds(2)).until(() -> pending() == 0);
    Thread.sleep(1200);
    assertThat(rooms.requireMemberCalls.get()).isEqualTo(1);
    assertThat(lifecycle.calls).isEmpty();
  }

  @Test
  @DisplayName("재시도를 기다리는 동안 그 방으로 SEND 하면 not-a-member로 통지한다")
  void rejectsSendWhileWaiting() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    failOnce();
    u2.subscribe("room", topic(room, "room"), "r-1");
    awaitWaiting();

    u2.sendTo(app(room, "chat"), "w-1", "{}");

    assertThat(json(u2.await(errorOfType("not-a-member")).body()).get("requestId").asString())
        .isEqualTo("w-1");
  }

  @Test
  @DisplayName("재시도를 기다리는 동안 같은 구독 id로 다시 SUBSCRIBE 하면 대기는 한 건이고, 성공하면 RECEIPT는 새 요청에 한 번만 간다")
  void keepsOneWaitForResubscribe() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    failOnce();
    u2.subscribe("room", topic(room, "room"), "r-a");
    awaitWaiting();
    failOnce();

    u2.subscribe("room", topic(room, "room"), "r-b");

    Awaitility.await()
        .atMost(Duration.ofSeconds(2))
        .until(() -> rooms.requireMemberCalls.get() >= 2);
    assertThat(pending()).isEqualTo(1);
    u2.awaitReceipt("r-b");
    Thread.sleep(1500);
    assertThat(u2.count(receipt("r-b"))).isEqualTo(1);
    assertThat(u2.count(receipt("r-a"))).isZero();
    assertThat(lifecycle.count("subscribed")).isEqualTo(1);
  }

  @Test
  @DisplayName(
      "재투입이 판정을 마친 직후·단순 브로커 처리 전에 같은 id를 풀고 다른 방 chat으로 다시 구독하면, 브로커의 그 id는 새 목적지 하나이고 "
          + "옛 방은 묶기·풀기 한 번씩이며 RECEIPT는 새 구독에만 간다")
  void movesSubscriptionIdToNewDestination() throws Exception {
    String room = createRoomWithU1U2();
    String other = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    String connectionId = connectionIdOf(U2);
    failOnce();
    afterAccess.onRetriedSubscribe(
        topic(room, "room"),
        () -> {
          try {
            u2.unsubscribe("shared");
            u2.subscribe("shared", topic(other, "chat"), "r-new");
          } catch (Exception e) {
            throw new IllegalStateException(e);
          }
          pause(300);
        });

    u2.subscribe("shared", topic(room, "room"), "r-old");

    u2.awaitReceipt("r-new");
    assertThat(afterAccess.steps).isEmpty();
    Thread.sleep(QUIET.toMillis());
    assertThat(brokerSubscribers(topic(other, "chat")).get(connectionId)).containsExactly("shared");
    assertThat(brokerSubscribers(topic(room, "room"))).doesNotContainKey(connectionId);
    messaging.convertAndSend(topic(room, "room"), (Object) Map.of("old", true));
    messaging.convertAndSend(topic(other, "chat"), (Object) Map.of("new", true));
    u2.await(f -> f.is("MESSAGE") && topic(other, "chat").equals(f.header("destination")));
    Thread.sleep(QUIET.toMillis());
    assertThat(u2.messages(topic(room, "room"))).isEmpty();
    assertThat(binding.acquired(room)).isEqualTo(1);
    assertThat(binding.released(room)).isEqualTo(1);
    assertThat(u2.count(receipt("r-old"))).isZero();
  }

  @Test
  @DisplayName("재시도를 기다리는 동안 강퇴되면 다음 재시도가 kicked로 통지하고 대기를 끝낸다")
  void endsWaitWhenKicked() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    failOnce();
    u2.subscribe("room", topic(room, "room"), "r-1");
    awaitWaiting();

    redis.opsForSet().add("cowatch:room:room:" + room + ":kicked", U2.toString());

    u2.await(errorOfType("kicked"));
    assertThat(pending()).isZero();
    assertThat(u2.count(receipt("r-1"))).isZero();
  }

  @Test
  @DisplayName("저장소 장애 중 한 연결이 서로 다른 구독 id 16개를 보내면 대기는 15이고 16번째는 기다리지 않고 버려 retry-overflow를 센다")
  void capsWaitsPerConnection() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    double overflowBefore = counter("yris.realtime.subscribe", "result", "retry-overflow");
    rooms.alwaysFail = () -> new QueryTimeoutException("redis timeout");

    for (int i = 0; i < 16; i++) {
      u2.subscribe("s-" + i, topic(room, "room"), null);
    }

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(
            () ->
                counter("yris.realtime.subscribe", "result", "retry-overflow")
                    == overflowBefore + 1);
    assertThat(pending()).isEqualTo(15);
    rooms.alwaysFail = null;
  }

  @Test
  @DisplayName(
      "바인딩이 순간 장애가 아닌 예외면 되돌리고 internal-error(500)로 통지하며, 다시 시도하지 않고 ERROR(방 ID와 예외)를 남기고 연결을 둔다")
  void reportsInternalErrorFromBinding() throws Exception {
    assertInternalError(
        () ->
            binding.onAcquire.add(
                () -> {
                  throw new IllegalStateException("binding broken");
                }),
        IllegalStateException.class);
  }

  @Test
  @DisplayName("참여 검사가 Lua 오류면 순간 장애로 보지 않고 internal-error(500)로 통지하며 다시 시도하지 않는다")
  void reportsInternalErrorFromScriptFailure() throws Exception {
    assertInternalError(
        () ->
            rooms.beforeRequireMember.add(
                roomId -> {
                  throw new RedisSystemException("ERR script", new IllegalStateException("lua"));
                }),
        RedisSystemException.class);
  }

  private void assertInternalError(Runnable inject, Class<? extends Exception> failure)
      throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    double errorBefore = counter("yris.realtime.subscribe", "result", "error");
    inject.run();

    try (CapturedLogs logs = CapturedLogs.of(RoomSubscriptions.class)) {
      u2.subscribe("room", topic(room, "room"), "r-1");

      JsonNode error = json(u2.await(errorOfType("internal-error")).body());
      assertThat(error.get("status").asInt()).isEqualTo(500);
      assertThat(error.get("destination").asString()).isEqualTo(topic(room, "room"));
      assertThat(logs.errors()).containsExactly("room subscribe failed roomId=" + room);
      assertThat(logs.fullTexts().getFirst()).contains(failure.getName());
    }
    Thread.sleep(1200);
    assertThat(pending()).isZero();
    assertThat(registry.hasPair(connectionIdOf(U2), room)).isFalse();
    assertThat(binding.released(room)).isEqualTo(binding.acquired(room));
    assertThat(counter("yris.realtime.subscribe", "result", "error")).isEqualTo(errorBefore + 1);
    assertThat(u2.isOpen()).isTrue();
  }

  @Test
  @DisplayName("구독 훅이 종료 중 거부를 던지면 되돌리고 통지·RECEIPT·재시도 없이 연결을 둔다")
  void dropsSilentlyWhenLifecycleStopped() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    lifecycle.onSubscribed.add(
        () -> {
          throw new SessionLifecycleStoppedException("stopping");
        });

    u2.subscribe("room", topic(room, "room"), "r-1");

    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> lifecycle.count("released") == 1);
    Thread.sleep(1200);
    assertThat(binding.released(room)).isEqualTo(1);
    assertThat(pending()).isZero();
    assertThat(rooms.requireMemberCalls.get()).isEqualTo(1);
    assertThat(u2.count(f -> f.is("MESSAGE") || f.is("RECEIPT"))).isEqualTo(2);
    assertThat(u2.isOpen()).isTrue();
  }

  @Test
  @DisplayName("해제 훅이 종료 중 거부를 던져도 로컬 정리는 끝나고 hook.failed·로그를 남기지 않는다")
  void swallowsStoppedReleaseHook() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("room", topic(room, "room"));
    double failedBefore = counter("yris.realtime.hook.failed", "hook", "released");
    lifecycle.onReleased =
        () -> {
          throw new SessionLifecycleStoppedException("stopping");
        };

    try (CapturedLogs logs = CapturedLogs.root()) {
      u2.unsubscribe("room");
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> lifecycle.count("released") == 1);
      Thread.sleep(QUIET.toMillis());

      assertThat(logs.events())
          .filteredOn(event -> event.loggerName().startsWith("com.yris.cowatch"))
          .isEmpty();
    }
    assertThat(registry.hasPair(connectionIdOf(U2), room)).isFalse();
    assertThat(binding.released(room)).isEqualTo(1);
    assertThat(counter("yris.realtime.hook.failed", "hook", "released")).isEqualTo(failedBefore);
  }
}
