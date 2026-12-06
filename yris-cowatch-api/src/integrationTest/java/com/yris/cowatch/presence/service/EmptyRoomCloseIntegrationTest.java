package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** 빈 방 종료 — 생성 직후 타이머, 마지막 이탈 뒤 60초, 처리기 결과 셋, 두 서버. */
class EmptyRoomCloseIntegrationTest extends RoomCloseIntegrationTestSupport {

  private void addTimer(TimerKind kind, String roomId, long score) {
    redis.opsForZSet().add(PresenceRedisKeys.TIMERS, kind.member(roomId), score);
  }

  @Nested
  @DisplayName("생성 직후")
  class AfterCreate {

    @Test
    @DisplayName(
        "새 방 사건 시각을 마감 기준으로 빈 방·유예를 60초 뒤로 걸고, 유예 기록은 지금 방장·방장 버전과 방을 만들 때 건 유예라는 원인이다 — 리스너가 늦게 돌아도 같다")
    void armsFromEventTime() {
      clock.setMillis(T + 300);

      roomCreated(R1, at(0));

      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + PERIOD));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + PERIOD));
      assertThat(hash(roomKey(R1, "host-grace")))
          .isEqualTo(
              Map.of(
                  "absentHost",
                  U1.toString(),
                  "hostVersion",
                  "0",
                  "held",
                  "0",
                  "cause",
                  "created"));
    }

    @Test
    @DisplayName("같은 방의 새 방 사건을 다시 받아도 빈 방 원소는 하나이고 첫 마감을 지킨다")
    void keepsFirstDeadlineOnRepeat() {
      roomCreated(R1, at(0));
      clock.setMillis(T + 1_000);

      roomCreated(R1, at(1_000));

      assertThat(redis.opsForZSet().rangeByScore(PresenceRedisKeys.TIMERS, 0, Double.MAX_VALUE))
          .containsOnlyOnce(TimerKind.EMPTY.member(R1));
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + PERIOD));
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + PERIOD));
    }

    @Test
    @DisplayName("생성 뒤 30초에 방장이 들어오면 빈 방·유예가 모두 풀리고 61초 스윕 뒤에도 방은 열려 있다")
    void firstSubscribeCancels() {
      roomCreated(R1, at(0));
      clock.setMillis(T + 30_000);

      subscribe("c1", U1, R1);

      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      assertThat(timer(TimerKind.GRACE, R1)).isNull();
      clock.setMillis(T + 61_000);
      sweeper.sweepOnce();
      verify(lifecycle, never()).end(anyString(), anyString());
      assertThat(rdsState(R1)).contains("LIVE/null");
    }

    @Test
    @DisplayName("아무도 들어오지 않으면 60초 스윕이 EMPTY_TIMEOUT으로 한 번 끝낸다")
    void endsUnvisitedRoom() {
      roomCreated(R1, at(0));
      clock.setMillis(T + PERIOD);

      sweeper.sweepOnce();

      verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
      assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
    }
  }

  @Nested
  @DisplayName("마지막 이탈 뒤")
  class AfterLastLeave {

    @Test
    @DisplayName("마지막 사람이 나간 뒤 59초 스윕은 열어 두고 60초 스윕이 한 번 끝낸다")
    void endsSixtySecondsAfterLastLeave() {
      subscribe("c1", U1, R1);
      subscribe("c2", U2, R1);
      clock.setMillis(T + 1_000);
      disconnect("c2", U2, R1);
      long t2 = T + 2_000;
      clock.setMillis(t2);
      disconnect("c1", U1, R1);

      clock.setMillis(t2 + 59_000);
      sweeper.sweepOnce();
      verify(lifecycle, never()).end(anyString(), anyString());
      assertThat(rdsState(R1)).contains("LIVE/null");

      clock.setMillis(t2 + PERIOD);
      sweeper.sweepOnce();
      verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
      assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
    }

    @Test
    @DisplayName("마감 0.5초 전에 누가 들어오면 빈 방 원소가 사라지고 다음 스윕은 끝내지 않는다")
    void rejoinBeforeDeadlineKeepsRoom() {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + PERIOD));

      clock.setMillis(T + 59_500);
      subscribe("c3", U2, R1);
      clock.setMillis(T + PERIOD);
      sweeper.sweepOnce();

      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
      verify(lifecycle, never()).end(anyString(), anyString());
      assertThat(emptyRooms.calls).isEmpty();
    }

    @Test
    @DisplayName("방장이 마지막 접속자였으면 같은 마감의 빈 방·유예 중 빈 방이 이긴다 — 처리기 한 번, 끝내기 한 번, 방장 교체 없음")
    void emptyWinsOverGraceAtSameDeadline() {
      subscribe("c1", U1, R1);
      disconnect("c1", U1, R1);
      assertThat(timer(TimerKind.GRACE, R1)).isEqualTo((double) (T + PERIOD));

      clock.setMillis(T + PERIOD);
      sweeper.sweepOnce();

      assertThat(emptyRooms.calls).containsExactly(R1);
      verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
      verify(lifecycle, never()).changeHost(anyString(), any(), anyString(), anyLong());
      assertThat(delegation.calls).isEmpty();
    }
  }

  @Nested
  @DisplayName("처리기 결과")
  class Outcomes {

    @Test
    @DisplayName("끝내기가 RDS 오류면 RETRY로 원소를 5초 뒤로 미루고 error·WARN을 남기며, 오류가 풀린 5초 뒤 스윕이 끝낸다")
    void retriesAfterRdsFailure() {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      long t = T + PERIOD;
      clock.setMillis(t);
      doThrow(new DataAccessResourceFailureException("rds down"))
          .doCallRealMethod()
          .when(lifecycle)
          .end(R1, "EMPTY_TIMEOUT");
      double before =
          counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "error");

      try (CapturedLogs logs = CapturedLogs.of(EmptyRoomCloser.class)) {
        sweeper.sweepOnce();

        assertThat(logs.warnings()).containsExactly("room.close.failed");
      }
      assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (t + 5_000));
      assertThat(counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "error"))
          .isEqualTo(before + 1);
      assertThat(rdsState(R1)).contains("LIVE/null");

      clock.setMillis(t + 5_000);
      sweeper.sweepOnce();

      verify(lifecycle, times(2)).end(R1, "EMPTY_TIMEOUT");
      assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
      assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    }

    @Test
    @DisplayName("RDS 행도 방 상태도 없는 방이면 처리기가 room-not-found를 받아 키를 지우고 ROOM_GONE이다")
    void roomGonePurgesKeys() {
      String gone = "r_" + UUID.randomUUID().toString().replace("-", "");
      redis.opsForHash().put(roomKey(gone, "users"), U2.toString(), "1");
      redis.opsForHash().put(roomKey(gone, "conns"), "c9", U2 + "|i9");
      redis.opsForSet().add(PresenceRedisKeys.ROOMS, gone);
      addTimer(TimerKind.EMPTY, gone, T - 1);
      double before =
          counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "gone");

      assertThat(closer.onEmptyExpired(gone)).isEqualTo(EmptyRoomOutcome.ROOM_GONE);

      assertThat(presenceLeftovers(gone)).isEmpty();
      assertThat(counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "gone"))
          .isEqualTo(before + 1);
    }

    @Test
    @DisplayName("방 상태가 없는 방의 빈 방 원소는 스윕이 처리기 없이 지우고, 다음 스윕도 처리기를 부르지 않는다")
    void sweepDropsElementOfAbsentRoom() {
      String gone = "r_" + UUID.randomUUID().toString().replace("-", "");
      addTimer(TimerKind.EMPTY, gone, T - 1);

      sweeper.sweepOnce();
      sweeper.sweepOnce();

      assertThat(timer(TimerKind.EMPTY, gone)).isNull();
      assertThat(emptyRooms.calls).isEmpty();
      verify(lifecycle, never()).end(anyString(), anyString());
    }
  }

  @Nested
  @DisplayName("두 서버")
  class TwoServers {

    @Test
    @DisplayName("두 서버가 같은 빈 방 원소를 같은 틱에 꺼내도 처리기와 끝내기는 한 번이다")
    void onlyOneServerCloses() throws Exception {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      clock.setMillis(T + PERIOD);
      CountDownLatch bothRead = new CountDownLatch(2);

      try (PresenceBundle i1 =
              PresenceBundle.create(
                  context, properties(), readingTogether(bothRead), delegation, emptyRooms);
          PresenceBundle i2 =
              PresenceBundle.create(
                  context, properties(), readingTogether(bothRead), delegation, emptyRooms)) {
        Future<?> a = side.submit(i1.sweeper::sweepOnce);
        Future<?> b = side.submit(i2.sweeper::sweepOnce);
        a.get(10, TimeUnit.SECONDS);
        b.get(10, TimeUnit.SECONDS);
      }

      assertThat(emptyRooms.calls).containsExactly(R1);
      verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
    }

    @Test
    @DisplayName("마감이 한 서버의 재배포 중에 지나도 다른 서버의 스윕이 한 번 끝낸다")
    void otherServerClosesDuringRestart() {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      clock.setMillis(T + PERIOD + 20_000);

      try (PresenceBundle i2 = PresenceBundle.create(context, properties(), repository)) {
        i2.sweeper.sweepOnce();
      }

      verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
      assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
    }

    /** 마감 지난 원소를 읽은 뒤 두 서버 모두 읽을 때까지 기다리는 저장소 — 둘이 같은 원소를 꺼낸 뒤 처리기로 간다. */
    private PresenceRedisRepository readingTogether(CountDownLatch bothRead) {
      PresenceRedisRepository spied = spy(new PresenceRedisRepository(redis, properties()));
      doAnswer(
              invocation -> {
                Object due = invocation.callRealMethod();
                bothRead.countDown();
                bothRead.await(5, TimeUnit.SECONDS);
                return due;
              })
          .doCallRealMethod()
          .when(spied)
          .dueTimers(any(), anyInt());
      return spied;
    }
  }
}
