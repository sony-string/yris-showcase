package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R3;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static com.yris.cowatch.common.stub.StubFixtures.U4;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.stub.StubFixtures;
import com.yris.cowatch.room.dto.interdomain.result.HostChangeResult;
import com.yris.cowatch.room.dto.interdomain.result.HostChangeResult.Outcome;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.awaitility.Awaitility;
import org.awaitility.core.ConditionTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class RoomLifecycleIntegrationTest extends RoomIntegrationTestSupport {

  private static final String UNKNOWN = "r_ffffffffffff7fff8fffffffffffffff";

  @MockitoSpyBean RoomRedisRepository roomRedis;
  @MockitoSpyBean RoomRowRepository rows;
  @Autowired RoomLifecycle lifecycle;
  @Autowired DataSource dataSource;

  /**
   * R1을 Redis에 되살려 둔다 — 대부분의 경우가 열린 방의 Redis 상태에서 시작한다. 고정 비번방 R2는 끝내 둔다 — 그 방장 U2가 어느 방의 방장도 아닌
   * 상태에서 시작하게(방을 만들거나, 다른 방 방장을 피하는 교체로 넘겨받을 수 있게).
   */
  @BeforeEach
  void restoreR1() {
    endFixtureRooms(StubFixtures.R2_UID);
    assertThat(get(U1, R1)).hasStatusOk();
    events.clear();
  }

  @Nested
  @DisplayName("종료")
  class End {

    @Test
    @DisplayName("RDS를 끝내고 방 키·요약·필터 집합을 지우며 작품 집계를 내리고 사건을 한 번 낸다")
    void endsRoom() {
      lifecycle.end(R1, "EMPTY_TIMEOUT");

      assertThat(row(R1))
          .containsEntry("status", "ENDED")
          .containsEntry("end_reason", "EMPTY_TIMEOUT");
      assertThat(row(R1).get("ended_at")).isNotNull();
      assertThat(redis.countExistingKeys(List.of(info(R1), members(R1), kicked(R1), joinOrder(R1))))
          .isZero();
      assertThat(redis.opsForHash().hasKey("cowatch:room:lobby:summary", R1)).isFalse();
      for (String scope : List.of("all", "public", "anime:17", "anime:17:public")) {
        assertThat(redis.opsForZSet().score("cowatch:room:lobby:viewers:" + scope, R1)).isNull();
        assertThat(redis.opsForZSet().score("cowatch:room:lobby:created:" + scope, R1)).isNull();
      }
      assertThat(redis.opsForHash().hasKey("cowatch:room:lobby:anime-count", "17")).isFalse();
      assertThat(events.of(RoomEnded.class))
          .singleElement()
          .extracting(RoomEnded::reason)
          .isEqualTo("EMPTY_TIMEOUT");
    }

    @Test
    @DisplayName("이미 끝난 방에 다시 부르면 RDS는 그대로이고 첫 사유로 사건을 다시 낸다")
    void endIsIdempotent() {
      String other = createA1Room(U3);
      lifecycle.end(R1, "EMPTY_TIMEOUT");
      Map<String, Object> first = row(R1);
      events.clear();

      lifecycle.end(R1, "EPISODE_COMPLETED");

      assertThat(row(R1)).isEqualTo(first);
      assertThat(redis.opsForHash().get("cowatch:room:lobby:anime-count", "17")).isEqualTo("1");
      assertThat(redis.opsForHash().hasKey("cowatch:room:lobby:summary", other)).isTrue();
      assertThat(events.of(RoomEnded.class))
          .singleElement()
          .extracting(RoomEnded::reason)
          .isEqualTo("EMPTY_TIMEOUT");
    }

    @Test
    @DisplayName("없는 방은 room-not-found, 모르는 사유는 IllegalArgumentException이다")
    void rejectsUnknown() {
      assertThatThrownBy(() -> lifecycle.end(UNKNOWN, "EMPTY_TIMEOUT"))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> assertThat(e.errorCode()).isEqualTo(RoomErrorCode.ROOM_NOT_FOUND));
      assertThatThrownBy(() -> lifecycle.end(R1, "GRACE_EXPIRED"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("GRACE_EXPIRED");
    }
  }

  @Nested
  @DisplayName("방장 교체")
  class ChangeHost {

    @Test
    @DisplayName("RDS 방장·버전을 올리고 Redis를 맞춘 뒤 새 값으로 사건을 한 번 내고 CHANGED를 돌려준다")
    void changesHost() {
      HostChangeResult result = lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);

      assertThat(result).isEqualTo(new HostChangeResult(Outcome.CHANGED, U2, 1));
      assertHost(U2, 1);
      assertThat(events.of(HostChanged.class))
          .singleElement()
          .extracting(HostChanged::newHostId, HostChanged::hostVersion)
          .containsExactly(U2, 1L);
    }

    @Test
    @DisplayName("같은 인자로 다시 부르면 SAME이고 같은 값으로 사건을 다시 낸다")
    void repeatIsSame() {
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
      events.clear();

      HostChangeResult result = lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);

      assertThat(result).isEqualTo(new HostChangeResult(Outcome.SAME, U2, 1));
      assertThat(events.of(HostChanged.class))
          .singleElement()
          .extracting(HostChanged::newHostId, HostChanged::hostVersion)
          .containsExactly(U2, 1L);
    }

    @Test
    @DisplayName("RDS 커밋 뒤 스크립트가 실패한 교체를 같은 인자로 다시 부르면 Redis를 옮겨 CHANGED이고 RDS 버전은 1 그대로다")
    void retryAfterScriptFailureCatchesUp() {
      AtomicBoolean failOnce = new AtomicBoolean(true);
      doAnswer(
              invocation -> {
                if (failOnce.getAndSet(false)) {
                  throw new RedisSystemException("script failed", new IllegalStateException());
                }
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .changeHost(eq(R1), any(), anyLong());
      assertThatThrownBy(() -> lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0))
          .isInstanceOf(RedisSystemException.class);
      assertThat(redis.opsForHash().get(info(R1), "hostId")).isEqualTo(U1.toString());

      HostChangeResult result = lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);

      assertThat(result).isEqualTo(new HostChangeResult(Outcome.CHANGED, U2, 1));
      assertHost(U2, 1);
      assertThat(events.of(HostChanged.class)).hasSize(1);
    }

    @Test
    @DisplayName("스크립트가 서버에서는 돌았는데 클라이언트만 시간 초과면 방 상태를 다시 읽어 교체로 보고 CHANGED와 사건 한 번을 낸다")
    void appliesScriptThatRanBeforeTimeout() {
      AtomicBoolean timeoutOnce = new AtomicBoolean(true);
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                if (timeoutOnce.getAndSet(false)) {
                  throw new QueryTimeoutException("redis command timed out");
                }
                return result;
              })
          .when(roomRedis)
          .changeHost(eq(R1), any(), anyLong());

      HostChangeResult result = lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);

      assertThat(result).isEqualTo(new HostChangeResult(Outcome.CHANGED, U2, 1));
      assertHost(U2, 1);
      assertThat(events.of(HostChanged.class))
          .singleElement()
          .extracting(HostChanged::newHostId, HostChanged::hostVersion)
          .containsExactly(U2, 1L);
    }

    @Test
    @DisplayName("시간 초과인데 스크립트가 돌지 않았으면(다시 읽은 방장이 그대로) 원래 예외를 올리고 사건을 내지 않는다")
    void rethrowsTimeoutWhenScriptDidNotRun() {
      doThrow(new QueryTimeoutException("redis command timed out"))
          .doCallRealMethod()
          .when(roomRedis)
          .changeHost(eq(R1), any(), anyLong());

      assertThatThrownBy(() -> lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0))
          .isInstanceOf(QueryTimeoutException.class);

      assertThat(redis.opsForHash().get(info(R1), "hostId")).isEqualTo(U1.toString());
      assertThat(events.of(HostChanged.class)).isEmpty();
    }

    @Test
    @DisplayName("다시 읽기도 실패하면 원래 시간 초과를 올린다 — 사건은 나가지 않고 접속 상태의 낡은 유예 정리가 잇는다")
    void rethrowsTimeoutWhenRereadFails() {
      AtomicBoolean timeoutOnce = new AtomicBoolean(true);
      AtomicBoolean rereadFails = new AtomicBoolean();
      doAnswer(
              invocation -> {
                Object result = invocation.callRealMethod();
                if (timeoutOnce.getAndSet(false)) {
                  rereadFails.set(true);
                  throw new QueryTimeoutException("redis command timed out");
                }
                return result;
              })
          .when(roomRedis)
          .changeHost(eq(R1), any(), anyLong());
      // 시간 초과 바로 뒤의 다시 읽기만 실패시킨다 — 교체 앞의 방 찾기도 같은 읽기를 쓴다.
      doAnswer(
              invocation -> {
                if (rereadFails.getAndSet(false)) {
                  throw new QueryTimeoutException("still timing out");
                }
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .findState(R1);

      assertThatThrownBy(() -> lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0))
          .isInstanceOf(QueryTimeoutException.class)
          .satisfies(e -> assertThat(e.getSuppressed()).hasSize(1));

      assertThat(events.of(HostChanged.class)).isEmpty();
    }

    @Test
    @DisplayName("비참여자·강퇴자는 not-a-member(RDS 그대로), 끝난 방은 room-ended, 없는 방은 room-not-found다")
    void rejectsByCase() {
      assertRejected(
          () -> lifecycle.changeHost(R1, U5, "GRACE_EXPIRED", 0), RoomErrorCode.NOT_A_MEMBER);
      assertRejected(
          () -> lifecycle.changeHost(R1, U4, "GRACE_EXPIRED", 0), RoomErrorCode.NOT_A_MEMBER);
      assertHost(U1, 0);
      assertRejected(
          () -> lifecycle.changeHost(R3, U1, "GRACE_EXPIRED", 0), RoomErrorCode.ROOM_ENDED);
      assertRejected(
          () -> lifecycle.changeHost(UNKNOWN, U1, "GRACE_EXPIRED", 0),
          RoomErrorCode.ROOM_NOT_FOUND);
    }

    @Test
    @DisplayName("사유가 GRACE_EXPIRED가 아니면 IllegalArgumentException이고 RDS·Redis·사건 모두 그대로다")
    void rejectsUnknownReason() {
      assertThatThrownBy(() -> lifecycle.changeHost(R1, U2, "MANUAL", 0))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("MANUAL");

      assertHost(U1, 0);
      assertThat(events.of(HostChanged.class)).isEmpty();
    }

    @Test
    @DisplayName("Redis가 비어 있어도 되살린 뒤 교체해 Redis 방장·버전이 RDS와 같다")
    void restoresBeforeChanging() {
      flushRedis();

      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);

      assertHost(U2, 1);
    }

    @Test
    @DisplayName("기대 버전이 어긋나면(방장 U2·1인데 기대 0) 바꾸지 않고 지금 값으로 SAME과 사건을 낸다")
    void staleExpectationIsSame() {
      lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0);
      events.clear();

      HostChangeResult result = lifecycle.changeHost(R1, U3, "GRACE_EXPIRED", 0);

      assertThat(result).isEqualTo(new HostChangeResult(Outcome.SAME, U2, 1));
      assertHost(U2, 1);
      assertThat(events.of(HostChanged.class))
          .singleElement()
          .extracting(HostChanged::newHostId, HostChanged::hostVersion)
          .containsExactly(U2, 1L);
    }
  }

  @Nested
  @DisplayName("교체 커밋 뒤 대상 강퇴 보정")
  class KickCorrection {

    /** RDS 방장이 (U2, 1)로 커밋됐지만 Redis는 아직 (U1, 0)이고, 그 사이 U2가 강퇴된 상태. */
    @BeforeEach
    void committedHostGotKicked() {
      jdbc.sql("UPDATE room SET host_uid = :h, host_version = 1 WHERE room_uid = :uid")
          .param("h", U2)
          .param("uid", uidOf(R1))
          .update();
      markKicked(U2);
    }

    @Test
    @DisplayName("RDS 버전을 기대값으로 한 번 더 교체해 이번 대상(U3, 2)으로 덮는다")
    void correctsOnce() {
      HostChangeResult result = lifecycle.changeHost(R1, U3, "GRACE_EXPIRED", 0);

      assertThat(result).isEqualTo(new HostChangeResult(Outcome.CHANGED, U3, 2));
      assertHost(U3, 2);
      assertThat(events.of(HostChanged.class))
          .singleElement()
          .extracting(HostChanged::newHostId, HostChanged::hostVersion)
          .containsExactly(U3, 2L);
    }

    @Test
    @DisplayName("보정 UPDATE 직전에 다른 교체가 먼저 커밋하면 조건부 UPDATE는 두 번뿐이고 RDS 값을 따른다")
    void yieldsToConcurrentCorrection() {
      join(U5, R1);
      injectBeforeSecondUpdate(U5, false);

      HostChangeResult result = lifecycle.changeHost(R1, U3, "GRACE_EXPIRED", 0);

      assertThat(result.hostId()).isEqualTo(U5);
      assertThat(result.hostVersion()).isEqualTo(2);
      assertHost(U5, 2);
      verify(rows, times(2)).changeHostIfExpected(any(), any(), anyLong(), any());
    }

    @Test
    @DisplayName("먼저 커밋한 교체의 대상도 강퇴됐으면 not-a-member이고 세 번째 UPDATE는 없다")
    void stopsAfterSecondAttempt() {
      join(U5, R1);
      injectBeforeSecondUpdate(U5, true);

      assertRejected(
          () -> lifecycle.changeHost(R1, U3, "GRACE_EXPIRED", 0), RoomErrorCode.NOT_A_MEMBER);
      verify(rows, times(2)).changeHostIfExpected(any(), any(), anyLong(), any());
    }

    /** 두 번째 조건부 UPDATE 직전에 다른 교체가 (대상, 2)를 커밋한 것처럼 RDS를 바꾼다. */
    private void injectBeforeSecondUpdate(UUID otherHost, boolean kickOther) {
      AtomicInteger calls = new AtomicInteger();
      doAnswer(
              invocation -> {
                if (calls.incrementAndGet() == 2) {
                  jdbc.sql("UPDATE room SET host_uid = :h, host_version = 2 WHERE room_uid = :uid")
                      .param("h", otherHost)
                      .param("uid", uidOf(R1))
                      .update();
                  if (kickOther) {
                    markKicked(otherHost);
                  }
                }
                return invocation.callRealMethod();
              })
          .when(rows)
          .changeHostIfExpected(any(), any(), anyLong(), any());
    }
  }

  @Nested
  @DisplayName("다른 방 방장")
  class HostElsewhere {

    @Test
    @DisplayName(
        "다른 방 방장을 피하는 교체는 대상이 다른 열린 방의 방장이면 RDS·Redis·사건 없이 HOST_ELSEWHERE이고, 그 방이 끝나면 넘겨받는다")
    void refusesHostOfAnotherLiveRoom() {
      String other = createA1Room(U2);
      events.clear();

      HostChangeResult refused =
          lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0);

      assertThat(refused).isEqualTo(HostChangeResult.hostElsewhere());
      assertThat(row(R1)).containsEntry("host_uid", U1).containsEntry("host_version", 0L);
      assertHost(U1, 0);
      assertThat(events.of(HostChanged.class)).isEmpty();

      lifecycle.end(other, "EMPTY_TIMEOUT");
      assertThat(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .isEqualTo(new HostChangeResult(Outcome.CHANGED, U2, 1));
    }

    @Test
    @DisplayName("그냥 교체는 대상이 다른 열린 방의 방장이어도 넘겨 그 사람이 두 방의 방장이 되고, 그 사람은 방을 더 만들지 못한다")
    void handsOverToHostOfAnotherLiveRoom() {
      createA1Room(U2);
      events.clear();

      assertThat(lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0))
          .isEqualTo(new HostChangeResult(Outcome.CHANGED, U2, 1));

      assertThat(row(R1)).containsEntry("host_uid", U2).containsEntry("host_version", 1L);
      assertHost(U2, 1);
      assertThat(events.of(HostChanged.class)).hasSize(1);
      assertThat(
              jdbc.sql("SELECT count(*) FROM room WHERE host_uid = :u AND status = 'LIVE'")
                  .param("u", U2)
                  .query(Long.class)
                  .single())
          .isEqualTo(2);
      MvcTestResult third = create(U2, roomBody("셋째 방", 17, 4127, 4138));
      assertThat(third).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(third)).isEqualTo("host-room-limit-reached");
    }

    @Test
    @DisplayName(
        "두 방이 다른 방 방장을 피하는 교체로 같은 사람에게 동시에 넘기면 사람 잠금이 줄을 세워 한 방만 CHANGED, 다른 방은 HOST_ELSEWHERE다")
    void serializesSamePersonAcrossRooms() throws Exception {
      String other = createA1Room(U3);
      assertThat(join(U2, other)).hasStatusOk();
      ExecutorService pool = Executors.newFixedThreadPool(2);
      try (Connection holder = dataSource.getConnection()) {
        holder.setAutoCommit(false);
        try (PreparedStatement lock =
            holder.prepareStatement(
                "SELECT pg_advisory_xact_lock(hashtextextended('cowatch.room-host:' || ?, 0))")) {
          lock.setString(1, U2.toString());
          lock.execute();
        }
        Future<HostChangeResult> first =
            pool.submit(
                () -> lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0));
        Future<HostChangeResult> second =
            pool.submit(
                () -> lifecycle.changeHostUnlessHostingElsewhere(other, U2, "GRACE_EXPIRED", 0));
        // 먼저 온 쪽이 잠금을 기다리기 시작하면, 늦은 쪽은 짧게만 기다리고 바로 푼다 — 먼저 온 쪽의 대기가 쿼리 시간 제한(2초)에 닿지 않게.
        // 늦은 쪽이 아직 오지 않았어도 앞쪽 커밋 뒤에 잠금을 잡으므로 결과는 같다.
        Awaitility.await()
            .atMost(java.time.Duration.ofSeconds(10))
            .until(() -> advisoryWaiters() >= 1);
        try {
          Awaitility.await()
              .atMost(java.time.Duration.ofSeconds(1))
              .until(() -> advisoryWaiters() >= 2);
        } catch (ConditionTimeoutException lateSecond) {
          // 늦은 쪽은 잠금 해제 뒤에 줄을 선다.
        }
        holder.rollback();

        List<Outcome> outcomes =
            List.of(
                first.get(10, TimeUnit.SECONDS).outcome(),
                second.get(10, TimeUnit.SECONDS).outcome());
        assertThat(outcomes).containsExactlyInAnyOrder(Outcome.CHANGED, Outcome.HOST_ELSEWHERE);
        assertThat(
                jdbc.sql("SELECT count(*) FROM room WHERE host_uid = :u AND status = 'LIVE'")
                    .param("u", U2)
                    .query(Long.class)
                    .single())
            .isEqualTo(1);
      } finally {
        pool.shutdownNow();
      }
    }

    @Test
    @DisplayName("후보 거르기는 이 방이 아닌 열린 방의 방장만 돌려주고, 빈 목록은 묻지 않는다")
    void listsHostsOfOtherLiveRooms() {
      createA1Room(U3);
      String ended = createA1Room(U4);
      lifecycle.end(ended, "EMPTY_TIMEOUT");
      clearInvocations(rows);

      assertThat(lifecycle.hostsElsewhere(R1, List.of(U1, U2, U3, U4, U5))).containsExactly(U3);
      assertThat(lifecycle.hostsElsewhere(R1, List.of())).isEmpty();
      verify(rows, times(2)).liveHostsAmong(any(), any());
    }
  }

  @Nested
  @DisplayName("동시성")
  class Concurrency {

    @Test
    @DisplayName("교체의 RDS 커밋과 교체 스크립트 사이에 방이 끝나면 교체는 room-ended이고 RDS는 ENDED·사유 그대로, Redis 방 키는 없다")
    void endWinsOverChange() {
      doAnswer(
              invocation -> {
                Object committed = invocation.callRealMethod();
                // 교체의 RDS 조건부 UPDATE가 커밋된 뒤, 교체 스크립트가 돌기 전에 방이 끝난다.
                lifecycle.end(R1, "EMPTY_TIMEOUT");
                return committed;
              })
          .when(rows)
          .changeHostIfExpected(any(), eq(U2), eq(0L), any());

      assertThatThrownBy(() -> lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> assertThat(e.errorCode()).isEqualTo(RoomErrorCode.ROOM_ENDED));

      assertThat(events.of(HostChanged.class)).isEmpty();
      assertThat(events.of(RoomEnded.class)).hasSize(1);
      assertThat(row(R1))
          .containsEntry("status", "ENDED")
          .containsEntry("end_reason", "EMPTY_TIMEOUT");
      assertThat(redis.countExistingKeys(List.of(info(R1), members(R1), joinOrder(R1)))).isZero();
    }

    @Test
    @DisplayName("교체 두 건이 겹치면 이긴 호출 스크립트가 먼저 돌 때 한 호출만 RDS를 바꾸고 이긴 쪽만 자기 대상으로 CHANGED다")
    void twoChangesWinnerScriptFirst() throws Exception {
      assertTwoConcurrentChanges(true);
    }

    @Test
    @DisplayName("교체 두 건이 겹치면 진 호출 스크립트가 먼저 돌 때도 결과가 같게 수렴한다")
    void twoChangesLoserScriptFirst() throws Exception {
      assertTwoConcurrentChanges(false);
    }

    /**
     * U2(이기는 쪽)·U3(지는 쪽) 교체를 겹친다. RDS UPDATE는 U2가 먼저 하게 하고, 스크립트는 {@code winnerScriptFirst}에 따라 순서를
     * 정한다.
     */
    private void assertTwoConcurrentChanges(boolean winnerScriptFirst) throws Exception {
      CountDownLatch winnerUpdated = new CountDownLatch(1);
      CountDownLatch firstScriptDone = new CountDownLatch(1);
      doAnswer(
              invocation -> {
                UUID target = invocation.getArgument(1);
                if (target.equals(U3)) {
                  winnerUpdated.await(5, TimeUnit.SECONDS);
                }
                Object result = invocation.callRealMethod();
                if (target.equals(U2)) {
                  winnerUpdated.countDown();
                }
                return result;
              })
          .when(rows)
          .changeHostIfExpected(any(), any(), anyLong(), any());
      String firstThread = winnerScriptFirst ? "winner" : "loser";
      doAnswer(
              invocation -> {
                if (!Thread.currentThread().getName().equals(firstThread)) {
                  firstScriptDone.await(5, TimeUnit.SECONDS);
                }
                Object result = invocation.callRealMethod();
                if (Thread.currentThread().getName().equals(firstThread)) {
                  firstScriptDone.countDown();
                }
                return result;
              })
          .when(roomRedis)
          .changeHost(eq(R1), any(), anyLong());

      HostChangeResult[] results = new HostChangeResult[2];
      Thread winner =
          new Thread(() -> results[0] = lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0), "winner");
      Thread loser =
          new Thread(() -> results[1] = lifecycle.changeHost(R1, U3, "GRACE_EXPIRED", 0), "loser");
      winner.start();
      loser.start();
      winner.join(10_000);
      loser.join(10_000);

      assertThat(results[0]).isEqualTo(new HostChangeResult(Outcome.CHANGED, U2, 1));
      assertThat(results[1].hostId()).isEqualTo(U2);
      assertThat(results[1].hostVersion()).isEqualTo(1);
      assertThat(
              List.of(results).stream()
                  .filter(
                      r ->
                          r.outcome() == Outcome.CHANGED
                              && r.hostId().equals(r == results[0] ? U2 : U3)))
          .hasSize(1);
      assertHost(U2, 1);
    }
  }

  @Nested
  @DisplayName("복구 중 쓰기")
  class DuringRestore {

    @Test
    @DisplayName("복구가 RDS를 읽은 뒤 방이 끝나면 Redis 방 키가 남지 않고 입장은 409 room-ended다")
    void endDuringRestore() {
      flushRedis();
      AtomicBoolean once = new AtomicBoolean(true);
      doAnswer(
              invocation -> {
                if (once.getAndSet(false)) {
                  lifecycle.end(R1, "EMPTY_TIMEOUT");
                }
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .restore(any(), any(), any(), any(), any(), any());

      MvcTestResult result = join(U2, R1);

      assertThat(result).hasStatus(HttpStatus.CONFLICT);
      assertThat(problemType(result)).isEqualTo("room-ended");
      assertThat(redis.countExistingKeys(List.of(info(R1), members(R1), joinOrder(R1)))).isZero();
      assertThat(events.of(RoomJoined.class)).isEmpty();
    }

    @Test
    @DisplayName("복구가 RDS를 읽은 뒤 방장이 바뀌면 되살린 Redis 방장·버전이 RDS를 따른다")
    void changeDuringRestore() {
      flushRedis();
      AtomicBoolean once = new AtomicBoolean(true);
      doAnswer(
              invocation -> {
                if (once.getAndSet(false)) {
                  jdbc.sql("UPDATE room SET host_uid = :h, host_version = 1 WHERE room_uid = :uid")
                      .param("h", U2)
                      .param("uid", uidOf(R1))
                      .update();
                }
                return invocation.callRealMethod();
              })
          .when(roomRedis)
          .restore(any(), any(), any(), any(), any(), any());

      assertThat(get(U1, R1)).hasStatusOk();

      assertHost(U2, 1);
    }
  }

  private Map<String, Object> row(String roomId) {
    return jdbc.sql(
            "SELECT status, end_reason, ended_at, host_uid, host_version FROM room WHERE room_uid = :uid")
        .param("uid", uidOf(roomId))
        .query()
        .singleRow();
  }

  /** RDS와 Redis 방장·버전이 모두 이 값이다. */
  private void assertHost(UUID host, long version) {
    assertThat(row(R1)).containsEntry("host_uid", host).containsEntry("host_version", version);
    assertThat(redis.opsForHash().get(info(R1), "hostId")).isEqualTo(host.toString());
    assertThat(redis.opsForHash().get(info(R1), "hostVersion")).isEqualTo(Long.toString(version));
  }

  private void markKicked(UUID user) {
    redis.opsForSet().remove(members(R1), user.toString());
    redis.opsForZSet().remove(joinOrder(R1), user.toString());
    redis.opsForSet().add(kicked(R1), user.toString());
  }

  private static void assertRejected(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable call, RoomErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            RoomAccessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }

  private long advisoryWaiters() {
    return jdbc.sql("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted")
        .query(Long.class)
        .single();
  }
}
