package com.yris.cowatch.common.realtime;

import static com.yris.cowatch.common.realtime.StompTestClient.errorOfType;
import static com.yris.cowatch.common.realtime.StompTestClient.roomNotice;
import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.room.service.RoomLifecycle;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;

/** 로컬 세션 감사 — 놓친 종료·강퇴·비참여 거두기, 방 하나의 저장소 실패, Redis를 비운 뒤, 추가 실행 합치기. 감사는 테스트가 직접 부른다. */
class AuditIntegrationTest extends RealtimeTestSupport {

  @Autowired LocalSessionAudit localAudit;
  @Autowired RoomLifecycle roomLifecycle;
  @Autowired JdbcTemplate jdbc;

  private static String key(String roomId, String kind) {
    return "cowatch:room:room:" + roomId + ":" + kind;
  }

  private void flushRedis() {
    redis.execute(
        (RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });
  }

  @Test
  @DisplayName(
      "제어 명령을 놓친 종료·강퇴·비참여를 감사가 거둔다 — 끝난 방은 개인 큐 room.ended(사유 null), 강퇴는 you-were-kicked, 비참여는 "
          + "not-a-member(방 알림 목적지), 연결은 남고 사유별로 한 번씩 센다")
  void detachesMissedChanges() throws Exception {
    String ended = createRoomWithU1U2();
    String kicked = createRoomWithU1U2();
    String left = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("ended", topic(ended, "sync"));
    u1.subscribeConfirmed("left", topic(left, "sync"));
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("kicked", topic(kicked, "sync"));
    double endedBefore = counter("yris.realtime.audit.detached", "reason", "ended");
    double kickedBefore = counter("yris.realtime.audit.detached", "reason", "kicked");
    double leftBefore = counter("yris.realtime.audit.detached", "reason", "not-a-member");
    control.mode = RealtimeProbes.SwitchableControlPublisher.Mode.DROP;
    roomLifecycle.end(ended, "EMPTY_TIMEOUT");
    redis.opsForSet().add(key(kicked, "kicked"), U2.toString());
    redis.opsForSet().remove(key(left, "members"), U1.toString());

    localAudit.runNow();

    JsonNode endedNotice = json(u1.await(roomNotice("room.ended")).body());
    assertThat(endedNotice.get("roomId").asString()).isEqualTo(ended);
    assertThat(endedNotice.get("payload").get("reason").isNull()).isTrue();
    u2.await(roomNotice("you-were-kicked"));
    JsonNode notMember = json(u1.await(errorOfType("not-a-member")).body());
    assertThat(notMember.get("destination").asString()).isEqualTo(topic(left, "room"));
    assertThat(registry.connectionsInRoom(ended)).isEmpty();
    assertThat(registry.connectionsInRoom(kicked)).isEmpty();
    assertThat(registry.connectionsInRoom(left)).isEmpty();
    assertThat(u1.isOpen()).isTrue();
    assertThat(u2.isOpen()).isTrue();
    assertThat(counter("yris.realtime.audit.detached", "reason", "ended"))
        .isEqualTo(endedBefore + 1);
    assertThat(counter("yris.realtime.audit.detached", "reason", "kicked"))
        .isEqualTo(kickedBefore + 1);
    assertThat(counter("yris.realtime.audit.detached", "reason", "not-a-member"))
        .isEqualTo(leftBefore + 1);
  }

  @Test
  @DisplayName("한 방의 대조만 저장소 오류면 그 방만 건너뛰어 audit.failed를 세고, 다른 방은 처리하며, 다음 주기에 그 방을 처리한다")
  void skipsFailingRoomUntilNextRound() throws Exception {
    String other = createRoomWithU1U2();
    StompTestClient u2 = ready(U2);
    u2.subscribeConfirmed("r1", topic(R1, "sync"));
    u2.subscribeConfirmed("other", topic(other, "sync"));
    redis.opsForSet().add(key(R1, "kicked"), U2.toString());
    redis.opsForSet().add(key(other, "kicked"), U2.toString());
    audit.failures.put(R1, () -> new QueryTimeoutException("redis timeout"));
    double failedBefore = counter("yris.realtime.audit.failed");

    localAudit.runNow();

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> !registry.hasPair(connectionIdOf(U2), other));
    // 방 처리 순서가 정해져 있지 않아 실패 방(R1)을 뒤에 볼 수 있다 — 그 회차가 끝나기를 지표로 기다린다.
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> counter("yris.realtime.audit.failed") >= failedBefore + 1);
    assertThat(registry.hasPair(connectionIdOf(U2), R1)).isTrue();
    assertThat(counter("yris.realtime.audit.failed")).isEqualTo(failedBefore + 1);
    audit.failures.clear();
    localAudit.runNow();
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> !registry.hasPair(connectionIdOf(U2), R1));
    // 짝을 뺀 뒤 알림은 송신 채널로 비동기로 나간다.
    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> u2.count(roomNotice("you-were-kicked")) >= 2);
    assertThat(u2.count(roomNotice("you-were-kicked"))).isEqualTo(2);
  }

  @Test
  @DisplayName("Redis를 비운 뒤의 감사는 방 상태 없음을 보고 방 찾기로 되살린 뒤 다시 대조해 아무것도 거두지 않는다")
  void restoresAbsentRoomBeforeJudging() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("r1", topic(R1, "sync"));
    flushRedis();
    int callsBefore = audit.calls.get();

    localAudit.runNow();

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> audit.calls.get() >= callsBefore + 2);
    Thread.sleep(QUIET.toMillis());
    assertThat(audit.calls.get()).isEqualTo(callsBefore + 2);
    assertThat(registry.hasPair(connectionIdOf(U1), R1)).isTrue();
    assertThat(u1.count(f -> f.is("MESSAGE"))).isZero();
  }

  @Test
  @DisplayName("끝난 지 25시간이 지나 방 찾기도 비는 방의 구독은 개인 큐 room.ended(사유 null) 뒤 거둔다")
  void detachesRoomBeyondRetention() throws Exception {
    String room = createRoomWithU1U2();
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("room", topic(room, "sync"));
    UUID roomUid =
        UUID.fromString(
            room.substring(2).replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5"));
    jdbc.update(
        "UPDATE room SET status = 'ENDED', end_reason = 'EMPTY_TIMEOUT',"
            + " ended_at = now() - interval '25 hours' WHERE room_uid = ?",
        roomUid);
    flushRedis();

    localAudit.runNow();

    JsonNode ended = json(u1.await(roomNotice("room.ended")).body());
    assertThat(ended.get("roomId").asString()).isEqualTo(room);
    assertThat(ended.get("payload").get("reason").isNull()).isTrue();
    assertThat(registry.connectionsInRoom(room)).isEmpty();
    assertThat(u1.isOpen()).isTrue();
  }

  @Test
  @DisplayName("감사가 도는 동안 추가 실행을 두 번 청하면 한 번으로 합쳐 뒤에 한 번만 더 돈다")
  void mergesExtraRuns() throws Exception {
    StompTestClient u1 = ready(U1);
    u1.subscribeConfirmed("r1", topic(R1, "sync"));
    CountDownLatch release = new CountDownLatch(1);
    audit.beforeEach =
        () -> {
          try {
            release.await(5, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        };
    int callsBefore = audit.calls.get();
    localAudit.runNow();
    Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> audit.running.get() == 1);

    localAudit.runNow();
    localAudit.runNow();
    release.countDown();

    Awaitility.await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> audit.calls.get() >= callsBefore + 2);
    Thread.sleep(QUIET.toMillis());
    assertThat(audit.calls.get()).isEqualTo(callsBefore + 2);
    assertThat(audit.maxRunning.get()).isEqualTo(1);
  }
}
