package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PurgeResult;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;

/** 종료 뒤처리 — 종료 명령 한 번, 키 청소, 발행을 기다리지 않는 처리기, 되살아난 방, 실행기 한계, 종료 기록. */
class RoomEndedCloseIntegrationTest extends RoomCloseIntegrationTestSupport {

  /** R1에 U2가 들어왔다 나가 빈 방 원소가 T + 60초에 걸린 상태. */
  private void emptyR1() {
    subscribe("c2", U2, R1);
    disconnect("c2", U2, R1);
  }

  @Autowired RoomCommandService commands;

  /** 새 공개방 — 방장은 새 사용자. 시스템 계정 명령이면 봇이 연 방이다. */
  private String createRoom(boolean bySystem) {
    return commands
        .create(
            new CreateRoomCommand(
                UUID.randomUUID(),
                bySystem ? "시계 봇 방" : "회원 방",
                RoomVisibility.PUBLIC,
                17,
                4127,
                4138,
                null,
                new UsageContext(null, false, null, bySystem)))
        .roomId();
  }

  private double endedOk(String botRoom) {
    return counter(
        "yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "ok", "bot_room", botRoom);
  }

  @Test
  @DisplayName(
      "FDH-336 케이스 33 — 10의 방·11의 방이 방 상태를 지우며 끝나면 yris.presence.room.ended{result=ok}의 bot_room이 참·거짓으로"
          + " 하나씩 오른다 (yris-docs/story/fdh-336-봇-시스템-계정/fdh-343-봇-구분-cowatch-api/spec.md §4)")
  void tagsEndedOkWithBotRoom() {
    String botRoom = createRoom(true);
    String memberRoom = createRoom(false);
    double botBefore = endedOk("true");
    double memberBefore = endedOk("false");

    assertThat(lifecycle.end(botRoom, "EMPTY_TIMEOUT")).isTrue();
    assertThat(endedOk("true")).isEqualTo(botBefore + 1);
    assertThat(endedOk("false")).isEqualTo(memberBefore);

    assertThat(lifecycle.end(memberRoom, "EMPTY_TIMEOUT")).isTrue();
    assertThat(endedOk("false")).isEqualTo(memberBefore + 1);
    assertThat(endedOk("true")).isEqualTo(botBefore + 1);
    awaitRoomClose();
  }

  private RoomEndedEnvelope publishedEnvelope() {
    ArgumentCaptor<RoomEndedEnvelope> envelope = ArgumentCaptor.forClass(RoomEndedEnvelope.class);
    verify(control).publishEnd(eq(R1), envelope.capture());
    return envelope.getValue();
  }

  @Test
  @DisplayName("생성 뒤 아무도 오지 않은 방은 60초 스윕에 끝나고, 종료 명령 한 번(EMPTY_TIMEOUT) 뒤 접속 상태 키·색인·타이머가 모두 사라진다")
  void closesUnvisitedRoomAndCleansUp() {
    roomCreated(R1, at(0));
    clock.setMillis(T + PERIOD);

    sweeper.sweepOnce();
    awaitRoomClose();

    verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
    assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
    RoomEndedEnvelope envelope = publishedEnvelope();
    assertThat(envelope.reason()).isEqualTo("EMPTY_TIMEOUT");
    assertThat(envelope.eventId()).matches("e_[0-9a-f]{32}");
    assertThat(envelope.at()).isEqualTo(at(PERIOD));
    assertThat(presenceLeftovers(R1)).isEmpty();
    assertThat(redis.hasKey(PresenceRedisKeys.roomInfo(R1))).isFalse();
  }

  @Test
  @DisplayName("종료 명령 발행이 2초 걸려도 처리기는 500ms 안에 돌아오고, 발행은 room-close- 스레드에서 한다")
  void handlerDoesNotWaitForPublish() {
    emptyR1();
    AtomicReference<String> publishThread = new AtomicReference<>();
    doAnswer(
            invocation -> {
              publishThread.set(Thread.currentThread().getName());
              Thread.sleep(2_000);
              return invocation.callRealMethod();
            })
        .when(control)
        .publishEnd(eq(R1), any());
    clock.setMillis(T + PERIOD);

    long started = System.nanoTime();
    assertThat(closer.onEmptyExpired(R1)).isEqualTo(EmptyRoomOutcome.ENDED);
    Duration took = Duration.ofNanos(System.nanoTime() - started);

    assertThat(took).isLessThan(Duration.ofMillis(500));
    awaitRoomClose();
    assertThat(publishThread.get()).startsWith("room-close-");
  }

  @Test
  @DisplayName("끝난 방에 끝내기를 다시 부르면 새 eventId로 종료 명령을 다시 내고, 청소는 할 것이 없다")
  void republishesWithNewEventIdOnRepeatedEnd() {
    emptyR1();
    clock.setMillis(T + PERIOD);
    sweeper.sweepOnce();
    awaitRoomClose();
    RoomEndedEnvelope first = publishedEnvelope();

    lifecycle.end(R1, "EMPTY_TIMEOUT");
    awaitRoomClose();

    ArgumentCaptor<RoomEndedEnvelope> envelopes = ArgumentCaptor.forClass(RoomEndedEnvelope.class);
    verify(control, times(2)).publishEnd(eq(R1), envelopes.capture());
    RoomEndedEnvelope second = envelopes.getAllValues().getLast();
    assertThat(second.eventId()).isNotEqualTo(first.eventId());
    assertThat(second.reason()).isEqualTo("EMPTY_TIMEOUT");
    assertThat(presenceLeftovers(R1)).isEmpty();
  }

  @Test
  @DisplayName("처리가 붙잡힌 RESET 종료 사건은, 그 사이 방이 다시 열리고 U1이 들어왔으면 풀린 뒤 발행·청소를 건너뛰고 DEBUG만 남긴다")
  void skipsRoomThatCameBackLive() throws Exception {
    CountDownLatch rechecking = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    doAnswer(
            invocation -> {
              rechecking.countDown();
              release.await(10, TimeUnit.SECONDS);
              return invocation.callRealMethod();
            })
        .when(roomQueries)
        .findStatuses(List.of(R1));

    lifecycle.end(R1, "RESET");
    await(rechecking);
    jdbc.sql(
            "UPDATE room SET status = 'LIVE', end_reason = NULL, ended_at = NULL"
                + " WHERE room_uid = :uid")
        .param("uid", uidOf(R1))
        .update();
    assertThat(roomAccess.find(R1)).isPresent();
    subscribe("c1", U1, R1);
    try (CapturedLogs logs = CapturedLogs.of(RoomEndedListener.class)) {
      release.countDown();
      awaitRoomClose();

      assertThat(logs.warnings()).isEmpty();
      assertThat(logs.errors()).isEmpty();
    }

    verify(control, never()).publishEnd(anyString(), any());
    verify(repository, never()).purgeRoom(R1);
    assertThat(hash(roomKey(R1, "users"))).containsEntry(U1.toString(), "1");
    assertThat(registry.hasPair("c1", R1)).isTrue();
  }

  @Test
  @DisplayName(
      "252 방 상태가 남고 RDS 행만 없는 방의 빈 방 원소는 처리기가 room-not-found로 청소를 불러 SKIPPED, ROOM_GONE이고 다음 스윕은 부르지 않는다")
  void roomGoneWithStateLeft() {
    emptyR1();
    jdbc.sql(
            "DELETE FROM room_participation WHERE room_id = (SELECT id FROM room WHERE room_uid = :uid)")
        .param("uid", uidOf(R1))
        .update();
    jdbc.sql("DELETE FROM room WHERE room_uid = :uid").param("uid", uidOf(R1)).update();
    clock.setMillis(T + PERIOD);
    double gone = counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "gone");

    sweeper.sweepOnce();
    sweeper.sweepOnce();

    assertThat(emptyRooms.calls).containsExactly(R1);
    verify(repository, times(1)).purgeRoom(R1);
    assertThat(repository.purgeRoom(R1)).isEqualTo(PurgeResult.SKIPPED);
    assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    assertThat(timer(TimerKind.GRACE, R1)).isNull();
    assertThat(counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "gone"))
        .isEqualTo(gone + 1);
  }

  @Nested
  @DisplayName("끝난 방 조회")
  class AfterEnd {

    @Test
    @DisplayName("끝난 직후 참여자 확인은 room-ended, 24시간 뒤는 room-not-found다")
    void requireMemberAfterEnd() {
      emptyR1();
      clock.setMillis(T + PERIOD);
      sweeper.sweepOnce();
      awaitRoomClose();

      assertThat(roomAccessError()).isEqualTo(RoomErrorCode.ROOM_ENDED);

      clock.setMillis(T + PERIOD + Duration.ofHours(24).toMillis() + 1);
      assertThat(roomAccessError()).isEqualTo(RoomErrorCode.ROOM_NOT_FOUND);
    }

    private RoomErrorCode roomAccessError() {
      try {
        roomAccess.requireMember(R1, U1);
      } catch (RoomAccessException e) {
        return (RoomErrorCode) e.errorCode();
      }
      return null;
    }
  }

  @Nested
  @DisplayName("종료 기록")
  class Record {

    @Test
    @DisplayName("빈 방 종료는 방 행의 종료 사유·시각만 채우고, 방 행 밖의 테이블(참여·방장 위임 기록 등)에는 한 행도 쓰지 않는다")
    void emptyTimeoutRecordsOnRoomRow() {
      Map<String, List<Map<String, Object>>> others = otherTables();
      emptyR1();
      clock.setMillis(T + PERIOD);

      sweeper.sweepOnce();
      awaitRoomClose();

      assertEndRecorded("EMPTY_TIMEOUT");
      assertThat(otherTables()).isEqualTo(others);
    }

    @Test
    @DisplayName("회차 완료 종료도 방 행의 종료 사유·시각만 채우고 다른 테이블에는 쓰지 않는다")
    void episodeCompletedRecordsOnRoomRow() {
      Map<String, List<Map<String, Object>>> others = otherTables();

      eventPublisher.publishEvent(new EpisodeCompleted(R1, new EpisodeRef(4138, 2, 12), 3, at(0)));
      awaitRoomClose();

      assertEndRecorded("EPISODE_COMPLETED");
      assertThat(otherTables()).isEqualTo(others);
    }

    private void assertEndRecorded(String reason) {
      Map<String, Object> row =
          jdbc.sql("SELECT status, end_reason, ended_at FROM room WHERE room_uid = :uid")
              .param("uid", uidOf(R1))
              .query()
              .singleRow();
      assertThat(row.get("status")).isEqualTo("ENDED");
      assertThat(row.get("end_reason")).isEqualTo(reason);
      assertThat(row.get("ended_at")).isNotNull();
    }

    /** 방 행 밖의 테이블 전부의 행 — 테이블마다 첫 열 순서. */
    private Map<String, List<Map<String, Object>>> otherTables() {
      Map<String, List<Map<String, Object>>> rows = new TreeMap<>();
      for (String table :
          jdbc.sql(
                  "SELECT table_name FROM information_schema.tables"
                      + " WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'"
                      + " AND table_name NOT IN ('room', 'flyway_schema_history')")
              .query(String.class)
              .list()) {
        rows.put(table, jdbc.sql("SELECT * FROM " + table + " ORDER BY 1").query().listOfRows());
      }
      assertThat(rows).containsKey("room_participation");
      return rows;
    }
  }

  @Nested
  @DisplayName("실행기 한계")
  class ExecutorLimits {

    @Test
    @DisplayName("대기열이 가득 차 있으면 종료 사건 발행자에게 예외 없이 WARN과 rejected{RoomEnded}만 남는다")
    void rejectsWhenQueueFull() throws Exception {
      CountDownLatch release = new CountDownLatch(1);
      try {
        fillRoomClose(release);
        double before = counter("yris.presence.room-close.rejected", "event", "RoomEnded");

        try (CapturedLogs logs = CapturedLogs.of(RoomCloseExecutor.class)) {
          assertThatCode(() -> lifecycle.end(R1, "EMPTY_TIMEOUT")).doesNotThrowAnyException();

          assertThat(logs.warnings()).containsExactly("room.close.rejected");
        }
        assertThat(counter("yris.presence.room-close.rejected", "event", "RoomEnded"))
            .isEqualTo(before + 1);
        assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
      } finally {
        release.countDown();
      }
      awaitRoomClose();
      verify(control, never()).publishEnd(anyString(), any());
    }

    @Test
    @DisplayName("멈출 때 대기 중인 종료 사건은 기다리지 않고 버리고, 다시 켜면 다음 사건을 처리한다")
    void dropsQueuedOnStop() throws Exception {
      // 끝난 방이어야 대기 작업이 돌았을 때 실제로 종료 명령을 낸다 — 버리지 않으면 아래 단언이 깨진다.
      jdbc.sql(
              "UPDATE room SET status = 'ENDED', end_reason = 'EMPTY_TIMEOUT', ended_at = now(),"
                  + " updated_at = now() WHERE room_uid = :uid")
          .param("uid", uidOf(R1))
          .update();
      CountDownLatch release = new CountDownLatch(1);
      int threads = roomCloseProperties.roomClose().executor().poolSize();
      for (int i = 0; i < threads; i++) {
        roomClose.submit("Blocker", "r_blocker", () -> awaitQuietly(release));
      }
      eventPublisher.publishEvent(new RoomEnded(R1, "EMPTY_TIMEOUT", at(0), false, false));

      long started = System.nanoTime();
      roomClose.stop();
      Duration took = Duration.ofNanos(System.nanoTime() - started);
      release.countDown();
      awaitRoomClose();
      roomClose.start();

      assertThat(took).isLessThan(RoomCloseExecutor.STOP_GRACE.plusMillis(500));
      verify(control, never()).publishEnd(anyString(), any());
      lifecycle.end(R1, "EMPTY_TIMEOUT");
      awaitRoomClose();
      verify(control, times(1)).publishEnd(eq(R1), any());
    }
  }
}
