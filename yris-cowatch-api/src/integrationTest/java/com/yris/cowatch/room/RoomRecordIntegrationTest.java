package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static com.yris.cowatch.common.stub.StubFixtures.U3;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.record.RoomRecordSubmitter;
import com.yris.cowatch.presence.dto.HandoverRecord;
import com.yris.cowatch.presence.repository.HostHandoverRepository;
import com.yris.cowatch.presence.service.HandoverRecordWriter;
import com.yris.cowatch.room.TestRecords.TestRecord;
import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.room.service.JoinRecord;
import com.yris.cowatch.room.service.JoinRecordWriter;
import com.yris.cowatch.room.service.KickRecord;
import com.yris.cowatch.room.service.KickRecordWriter;
import com.yris.cowatch.room.service.RoomIds;
import com.yris.cowatch.room.service.RoomRecordDispatcher;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import tools.jackson.databind.JsonNode;

/**
 * 방 기록 경로 — 참여·강퇴·위임 기록의 재시도·보류 목록·주기 반영·종류 분기.
 *
 * <p>재시도 간격을 짧게 덮고, 주기 반영은 테스트가 직접 부르도록 주기를 길게 둔다. 실행기는 스레드 하나·대기열 하나로 좁혀 거절을 재현할 수 있게 한다.
 */
@Import(TestRecords.class)
@TestPropertySource(
    properties = {
      "yris.room.record.retry-delays=20ms,20ms,20ms",
      "yris.room.record.pending-flush-interval=1h",
      "yris.room.record.max-threads=1",
      "yris.room.record.queue-capacity=1"
    })
class RoomRecordIntegrationTest extends RoomIntegrationTestSupport {

  private static final String PENDING = "cowatch:room:record-pending";

  @MockitoSpyBean RoomRowRepository rows;
  @Autowired RoomRecordSubmitter submitter;
  @Autowired RoomRecordDispatcher dispatcher;
  @Autowired KickRecordWriter kickWriter;
  @MockitoSpyBean HostHandoverRepository handovers;
  @Autowired HandoverRecordWriter handoverWriter;

  @BeforeEach
  void resetTestRecords() {
    TestRecords.reset();
  }

  @Nested
  @DisplayName("참여 기록")
  class JoinRecords {

    @Test
    @DisplayName("강퇴 기록이 먼저 만든 더 늦은 참여 행은 입장 시각을 이른 값으로 고치고 강퇴 칸은 두고 간다")
    void keepsEarlierJoinTime() {
      Instant joinedAt = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(600);
      jdbc.sql(
              """
              INSERT INTO room_participation (room_id, user_uid, joined_at, kicked_at, kicked_by)
              SELECT id, :u, now(), now(), :by FROM room WHERE room_uid = :uid
              """)
          .param("u", U5)
          .param("by", U1)
          .param("uid", uidOf(R1))
          .update();

      submitter.submit(new JoinRecord(R1, U5, joinedAt));

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(
              () ->
                  assertThat(participation(U5))
                      .containsEntry("joined_at", java.sql.Timestamp.from(joinedAt))
                      .containsEntry("kicked_by", U1));
      assertThat(participation(U5).get("kicked_at")).isNotNull();
    }

    @Test
    @DisplayName("쓰기가 두 번 실패해도 세 번째에 행이 생기고 보류 목록은 비어 있다")
    void retriesUntilWritten() {
      failUpserts(2);
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — 어느 방의 방장도 아닌 사용자가 만든다.
      String roomId = createA1Room(U3);

      join(U2, roomId);

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(participationRows(roomId, U2)).isEqualTo(1));
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    @Test
    @DisplayName("재시도를 다 쓰면 보류 목록에 넣고 실패 지표를 올리며, 주기 반영이 행을 쓰고 목록을 비운다")
    void parksAfterRetriesThenFlushes() {
      double failedBefore = counter("yris.room.record.failed");
      failUpserts(4);
      // R1의 방장 U1은 방을 더 만들지 못한다(방장 방 수 상한 1) — 어느 방의 방장도 아닌 사용자가 만든다.
      String roomId = createA1Room(U3);

      join(U2, roomId);

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(redis.opsForList().size(PENDING)).isEqualTo(1));
      assertThat(counter("yris.room.record.failed")).isEqualTo(failedBefore + 1);
      assertThat(participationRows(roomId, U2)).isZero();

      dispatcher.flushPending();

      assertThat(participationRows(roomId, U2)).isEqualTo(1);
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    @Test
    @DisplayName("반영 작업은 RDS에 쓰는 순간에도 항목을 목록에 둔 채이고, 쓰기에서 멈추면 그대로 남는다")
    void keepsItemWhenFlushBreaks() {
      String item = joinJson(R1, U5);
      redis.opsForList().rightPush(PENDING, item);
      List<List<String>> seenWhileWriting = new ArrayList<>();
      doAnswer(
              invocation -> {
                seenWhileWriting.add(redis.opsForList().range(PENDING, 0, -1));
                throw new QueryTimeoutException("stopped before write");
              })
          .when(rows)
          .upsertParticipation(any(), any(), any());

      dispatcher.flushPending();

      assertThat(seenWhileWriting).containsExactly(List.of(item));
      assertThat(redis.opsForList().range(PENDING, 0, -1)).containsExactly(item);
    }

    @Test
    @DisplayName("RDS 쿼리 실패 중 반영 작업은 시작 때 길이만큼만 시도하고 목록 길이를 줄이지 않는다")
    void flushesOnlyStartingLength() {
      for (int i = 0; i < 3; i++) {
        redis.opsForList().rightPush(PENDING, joinJson(R1, UUID.randomUUID()));
      }
      AtomicInteger attempts = new AtomicInteger();
      doAnswer(
              invocation -> {
                if (attempts.incrementAndGet() == 1) {
                  redis.opsForList().rightPush(PENDING, joinJson(R1, UUID.randomUUID()));
                }
                throw new QueryTimeoutException("db slow");
              })
          .when(rows)
          .upsertParticipation(any(), any(), any());

      dispatcher.flushPending();

      verify(rows, times(3)).upsertParticipation(any(), any(), any());
      assertThat(redis.opsForList().size(PENDING)).isEqualTo(4);
    }

    @Test
    @DisplayName("RDS 연결 불가 중 반영 작업은 첫 항목에서 회차를 끊어 RDS 시도가 1회이고 목록 길이를 줄이지 않는다")
    void stopsRoundWhenDatabaseUnreachable() {
      for (int i = 0; i < 3; i++) {
        redis.opsForList().rightPush(PENDING, joinJson(R1, UUID.randomUUID()));
      }
      doThrow(new CannotGetJdbcConnectionException("pool exhausted"))
          .when(rows)
          .upsertParticipation(any(), any(), any());

      dispatcher.flushPending();

      verify(rows, times(1)).upsertParticipation(any(), any(), any());
      assertThat(redis.opsForList().size(PENDING)).isEqualTo(3);
    }

    @Test
    @DisplayName("방 행이 없는 참여 기록은 ERROR를 남기고 버리며 보류 목록에 넣지 않는다")
    void dropsRecordWithoutRoom() {
      try (CapturedLogs logs = CapturedLogs.of(JoinRecordWriter.class)) {
        submitter.submit(new JoinRecord("r_0192b3c45d6e7f809a1b2c3d4e5f6a7c", U1, Instant.now()));

        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(logs.errors()).hasSize(1));
      }
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }
  }

  @Nested
  @DisplayName("강퇴 기록")
  class KickRecords {

    private final Instant kickedAt = Instant.parse("2026-09-30T00:10:00.123Z");

    @Test
    @DisplayName("입장 기록보다 먼저 도착하면 입장 시각을 강퇴 시각으로 행을 만들고, 더 이른 입장 기록이 와도 강퇴 칸은 그대로다")
    void kickArrivesBeforeJoin() {
      submitter.submit(new KickRecord(R1, U5, U1, kickedAt));
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(
              () ->
                  assertThat(participation(U5))
                      .containsEntry("joined_at", Timestamp.from(kickedAt))
                      .containsEntry("kicked_at", Timestamp.from(kickedAt))
                      .containsEntry("kicked_by", U1));

      Instant joinedAt = kickedAt.minusSeconds(300);
      submitter.submit(new JoinRecord(R1, U5, joinedAt));

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(
              () ->
                  assertThat(participation(U5))
                      .containsEntry("joined_at", Timestamp.from(joinedAt))
                      .containsEntry("kicked_at", Timestamp.from(kickedAt))
                      .containsEntry("kicked_by", U1));
    }

    @Test
    @DisplayName("쓰기가 두 번 실패해도 세 번째에 반영되고 보류 목록은 비어 있다")
    void retriesKick() {
      failKicks(2);

      submitter.submit(new KickRecord(R1, U5, U1, kickedAt));

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(participation(U5).get("kicked_at")).isNotNull());
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    @Test
    @DisplayName(
        "재시도를 다 쓰면 {type: KICK, roomId, userId, kickedBy, at} 항목으로 보류하고 주기 반영이 행을 쓴 뒤 목록을 비운다")
    void parksAndFlushesKick() {
      double failedBefore = counter("yris.room.record.failed");
      failKicks(4);

      submitter.submit(new KickRecord(R1, U5, U1, kickedAt));

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(redis.opsForList().size(PENDING)).isEqualTo(1));
      assertThat(JSON.readTree(redis.opsForList().index(PENDING, 0)))
          .isEqualTo(
              JSON.readTree(
                  """
                  {"type": "KICK", "roomId": "%s", "userId": "%s", "kickedBy": "%s",
                   "at": "2026-09-30T00:10:00.123Z"}
                  """
                      .formatted(R1, U5, U1)));
      assertThat(counter("yris.room.record.failed")).isEqualTo(failedBefore + 1);

      dispatcher.flushPending();

      assertThat(participation(U5))
          .containsEntry("kicked_at", Timestamp.from(kickedAt))
          .containsEntry("kicked_by", U1);
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    @Test
    @DisplayName("같은 강퇴 기록을 두 번 반영하거나 다른 시각·실행자의 두 번째 강퇴 기록이 와도 첫 값이 남고 ERROR는 없다")
    void keepsFirstKick() {
      try (CapturedLogs writerLogs = CapturedLogs.of(KickRecordWriter.class)) {
        kickWriter.write(new KickRecord(R1, U5, U1, kickedAt));
        kickWriter.write(new KickRecord(R1, U5, U1, kickedAt));
        kickWriter.write(new KickRecord(R1, U5, U2, kickedAt.plusSeconds(60)));

        assertThat(participation(U5))
            .containsEntry("kicked_at", Timestamp.from(kickedAt))
            .containsEntry("kicked_by", U1);
        assertThat(writerLogs.errors()).isEmpty();
      }
    }

    @Test
    @DisplayName("방 행이 없는 강퇴 기록은 ERROR를 남기고 버리며 보류 목록에 넣지 않는다")
    void dropsKickWithoutRoom() {
      try (CapturedLogs logs = CapturedLogs.of(KickRecordWriter.class)) {
        submitter.submit(new KickRecord("r_0192b3c45d6e7f809a1b2c3d4e5f6a7c", U5, U1, kickedAt));

        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(logs.errors()).hasSize(1));
      }
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    private void failKicks(int times) {
      AtomicInteger left = new AtomicInteger(times);
      doAnswer(
              invocation -> {
                if (left.getAndDecrement() > 0) {
                  throw new DataAccessResourceFailureException("injected");
                }
                return invocation.callRealMethod();
              })
          .when(rows)
          .kickParticipation(any(), any(), any(), any());
    }
  }

  @Nested
  @DisplayName("위임 기록")
  class HandoverRecords {

    private final Instant handedOverAt = Instant.parse("2026-09-30T00:20:00.456Z");

    private HandoverRecord handover(UUID newHost, long version, Instant at) {
      return new HandoverRecord(R1, U1, newHost, version, "GRACE_EXPIRED", at);
    }

    @Test
    @DisplayName("쓰기가 두 번 실패해도 세 번째에 한 행이 생기고 보류 목록은 비어 있다")
    void retriesHandover() {
      failHandovers(2);

      submitter.submit(handover(U2, 1, handedOverAt));

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(handoverRows(R1)).hasSize(1));
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    @Test
    @DisplayName(
        "재시도를 다 쓰면 {type: HANDOVER, roomId, previousHostId, newHostId, hostVersion, reason, at} "
            + "항목으로 보류하고 주기 반영이 한 행을 쓴 뒤 목록을 비운다")
    void parksAndFlushesHandover() {
      failHandovers(4);

      submitter.submit(handover(U2, 1, handedOverAt));

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(redis.opsForList().size(PENDING)).isEqualTo(1));
      assertThat(JSON.readTree(redis.opsForList().index(PENDING, 0)))
          .isEqualTo(
              JSON.readTree(
                  """
                  {"type": "HANDOVER", "roomId": "%s", "previousHostId": "%s", "newHostId": "%s",
                   "hostVersion": 1, "reason": "GRACE_EXPIRED", "at": "2026-09-30T00:20:00.456Z"}
                  """
                      .formatted(R1, U1, U2)));

      dispatcher.flushPending();

      assertThat(handoverRows(R1))
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row).containsEntry("previous_host_uid", U1);
                assertThat(row).containsEntry("new_host_uid", U2);
                assertThat(row).containsEntry("host_version", 1L);
                assertThat(row).containsEntry("reason", "GRACE_EXPIRED");
                assertThat(row).containsEntry("handed_over_at", Timestamp.from(handedOverAt));
              });
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    @Test
    @DisplayName("같은 위임 기록을 두 번 반영해도 한 행이고 ERROR는 없다")
    void keepsSingleRowForSameHandover() {
      try (CapturedLogs writerLogs = CapturedLogs.of(HandoverRecordWriter.class)) {
        handoverWriter.write(handover(U2, 1, handedOverAt));
        handoverWriter.write(handover(U2, 1, handedOverAt));

        assertThat(handoverRows(R1)).hasSize(1);
        assertThat(writerLogs.errors()).isEmpty();
      }
    }

    @Test
    @DisplayName("같은 방·방장 버전에 다른 새 방장·시각의 두 번째 기록이 와도 첫 값이 남는다")
    void keepsFirstHandover() {
      handoverWriter.write(handover(U2, 1, handedOverAt));
      handoverWriter.write(handover(U3, 1, handedOverAt.plusSeconds(1)));

      assertThat(handoverRows(R1))
          .singleElement()
          .satisfies(
              row -> {
                assertThat(row).containsEntry("new_host_uid", U2);
                assertThat(row).containsEntry("handed_over_at", Timestamp.from(handedOverAt));
              });
    }

    @Test
    @DisplayName("방 행이 없는 위임 기록은 ERROR를 남기고 버리며 보류 목록에 넣지 않는다")
    void dropsHandoverWithoutRoom() {
      try (CapturedLogs logs = CapturedLogs.of(HandoverRecordWriter.class)) {
        submitter.submit(
            new HandoverRecord(
                "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c", U1, U2, 1, "GRACE_EXPIRED", handedOverAt));

        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(logs.errors()).hasSize(1));
      }
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    private void failHandovers(int times) {
      AtomicInteger left = new AtomicInteger(times);
      doAnswer(
              invocation -> {
                if (left.getAndDecrement() > 0) {
                  throw new DataAccessResourceFailureException("injected");
                }
                return invocation.callRealMethod();
              })
          .when(handovers)
          .insert(any(), any(), any(), anyLong(), any(), any());
    }

    private List<java.util.Map<String, Object>> handoverRows(String roomId) {
      return jdbc.sql(
              """
              SELECT h.previous_host_uid, h.new_host_uid, h.host_version, h.reason, h.handed_over_at
              FROM room_host_handover h JOIN room r ON r.id = h.room_id WHERE r.room_uid = :uid
              """)
          .param("uid", RoomIds.parse(roomId).orElseThrow())
          .query()
          .listOfRows();
    }
  }

  @Nested
  @DisplayName("기록 종류 분기")
  class Types {

    @Test
    @DisplayName("테스트 종류 기록도 같은 경로로 재시도해 세 번째에 그 작성기가 반영한다")
    void retriesTestType() {
      TestRecords.FAILURES_LEFT.set(2);

      submitter.submit(new TestRecord(R1, "third-time"));

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(TestRecords.WRITTEN).containsExactly("third-time"));
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    @Test
    @DisplayName("재시도를 다 쓴 테스트 종류 기록은 {type: TEST} 항목으로 보류되고 주기 반영이 그 작성기로 쓴다")
    void parksAndFlushesTestType() {
      TestRecords.FAILURES_LEFT.set(4);

      submitter.submit(new TestRecord(R1, "parked"));

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(() -> assertThat(redis.opsForList().size(PENDING)).isEqualTo(1));
      assertThat(JSON.readTree(redis.opsForList().index(PENDING, 0)).get("type").asString())
          .isEqualTo("TEST");

      dispatcher.flushPending();

      assertThat(TestRecords.WRITTEN).containsExactly("parked");
      assertThat(redis.opsForList().size(PENDING)).isZero();
    }

    @Test
    @DisplayName("작성기가 없는 종류의 항목은 지우지 않고 ERROR를 남기며 나머지 항목은 반영한다")
    void keepsUnknownType() {
      String unknown = "{\"type\":\"NOPE\",\"roomId\":\"" + R1 + "\"}";
      redis.opsForList().rightPush(PENDING, unknown);
      redis.opsForList().rightPush(PENDING, joinJson(R1, U5));

      try (CapturedLogs logs = CapturedLogs.of(RoomRecordDispatcher.class)) {
        dispatcher.flushPending();

        assertThat(logs.errors()).anyMatch(line -> line.contains("NOPE"));
      }
      assertThat(redis.opsForList().range(PENDING, 0, -1)).containsExactly(unknown);
      assertThat(participation(U5)).isNotEmpty();
    }
  }

  @Nested
  @DisplayName("실행기 거절")
  class Rejection {

    @Test
    @DisplayName("대기열이 차서 제출을 거절하면 그 기록을 보류 목록에 넣어 잃지 않는다")
    void parksRejectedRecord() throws Exception {
      TestRecords.gate = new CountDownLatch(1);
      try {
        submitter.submit(new TestRecord(R1, "running"));
        // 첫 기록이 하나뿐인 스레드를 붙잡을 때까지 기다린다 — 그 뒤로 대기열 한 칸, 그다음은 거절이다.
        assertThat(TestRecords.started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        submitter.submit(new TestRecord(R1, "queued"));
        submitter.submit(new TestRecord(R1, "rejected"));

        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(redis.opsForList().size(PENDING)).isEqualTo(1));
        assertThat(JSON.readTree(redis.opsForList().index(PENDING, 0)).get("note").asString())
            .isEqualTo("rejected");
      } finally {
        TestRecords.gate.countDown();
      }
      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .untilAsserted(
              () -> assertThat(TestRecords.WRITTEN).containsExactlyInAnyOrder("running", "queued"));
    }

    @Test
    @DisplayName("거절된 강퇴 기록도 {type: KICK} 항목으로 보류해 잃지 않는다")
    void parksRejectedKick() throws Exception {
      TestRecords.gate = new CountDownLatch(1);
      try {
        submitter.submit(new TestRecord(R1, "running"));
        assertThat(TestRecords.started.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        submitter.submit(new TestRecord(R1, "queued"));
        submitter.submit(new KickRecord(R1, U5, U1, Instant.parse("2026-09-30T00:10:00Z")));

        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .untilAsserted(() -> assertThat(redis.opsForList().size(PENDING)).isEqualTo(1));
        JsonNode parked = JSON.readTree(redis.opsForList().index(PENDING, 0));
        assertThat(parked.get("type").asString()).isEqualTo("KICK");
        assertThat(parked.get("kickedBy").asString()).isEqualTo(U1.toString());
      } finally {
        TestRecords.gate.countDown();
      }
    }
  }

  private void failUpserts(int times) {
    AtomicInteger left = new AtomicInteger(times);
    doAnswer(
            invocation -> {
              if (left.getAndDecrement() > 0) {
                throw new DataAccessResourceFailureException("injected");
              }
              return invocation.callRealMethod();
            })
        .when(rows)
        .upsertParticipation(any(), any(), any());
  }

  private static String joinJson(String roomId, UUID user) {
    return "{\"type\":\"JOIN\",\"roomId\":\"%s\",\"userId\":\"%s\",\"at\":\"2026-09-30T00:00:00Z\"}"
        .formatted(roomId, user);
  }

  private java.util.Map<String, Object> participation(UUID user) {
    return jdbc
        .sql("SELECT joined_at, kicked_at, kicked_by FROM room_participation WHERE user_uid = :u")
        .param("u", user)
        .query()
        .listOfRows()
        .stream()
        .findFirst()
        .orElse(java.util.Map.of());
  }

  private long participationRows(String roomId, UUID user) {
    return jdbc.sql(
            "SELECT count(*) FROM room_participation p JOIN room r ON r.id = p.room_id"
                + " WHERE r.room_uid = :uid AND p.user_uid = :user")
        .param("uid", uidOf(roomId))
        .param("user", user)
        .query(Long.class)
        .single();
  }
}
