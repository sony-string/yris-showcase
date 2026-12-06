package com.yris.cowatch.room;

import static com.yris.cowatch.common.stub.StubFixtures.R3_UID;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.yris.cowatch.guest.service.GuestPurgeJob;
import com.yris.cowatch.guest.service.GuestPurgeService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * 비회원 정리 — 접속 기록 90일, 마지막 이용부터 90일 지난 비회원의 같이보기 기록, 회원 기록은 건드리지 않음, 여러 대 중 한 번.
 *
 * <p>방 시험 지원(고정 방·DB·Redis 초기화)을 쓰려고 방 시험 패키지에 둔다. 끝난 고정 방 R3에 참여·위임·방장 기록을 심어 본다.
 */
class GuestPurgeIntegrationTest extends RoomIntegrationTestSupport {

  /** 마지막 이용 91일 전 — 지울 비회원. */
  private static final UUID OLD = UUID.fromString("00000000-0000-7000-8000-0000000000a1");

  /** 마지막 이용 90일 + 1분 전 — 경계 바로 바깥이라 지운다. */
  private static final UUID EDGE_OUT = UUID.fromString("00000000-0000-7000-8000-0000000000a2");

  /** 마지막 이용 90일 - 1분 전 — 경계 바로 안쪽이라 남긴다. */
  private static final UUID EDGE_IN = UUID.fromString("00000000-0000-7000-8000-0000000000a3");

  /** 회원 — 비회원 표에 없다. 기록이 오래돼도 남아야 한다. 고정 사용자와 겹치지 않게 따로 둔다(고정 방의 참여 행과 부딪히지 않게). */
  private static final UUID MEMBER = UUID.fromString("00000000-0000-7000-8000-0000000000b1");

  @Autowired GuestPurgeJob job;
  @MockitoSpyBean GuestPurgeService purges;

  private Instant now;
  private long r3;

  @BeforeEach
  void seed() {
    now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    r3 =
        jdbc.sql("SELECT id FROM room WHERE room_uid = :uid")
            .param("uid", R3_UID)
            .query(Long.class)
            .single();
    guest(OLD, now.minus(Duration.ofDays(91)));
    guest(EDGE_OUT, now.minus(Duration.ofDays(90)).minus(Duration.ofMinutes(1)));
    guest(EDGE_IN, now.minus(Duration.ofDays(90)).plus(Duration.ofMinutes(1)));
  }

  private void guest(UUID guestId, Instant lastSeen) {
    jdbc.sql(
            "INSERT INTO guest (guest_uid, first_seen_at, last_seen_at) VALUES (:id, :first, :last)")
        .param("id", guestId)
        .param("first", utc(lastSeen.minus(Duration.ofDays(1))))
        .param("last", utc(lastSeen))
        .update();
  }

  private void access(UUID guestId, Instant at) {
    jdbc.sql(
            "INSERT INTO guest_access (guest_uid, kind, client_ip, accessed_at)"
                + " VALUES (:id, 'CONNECT', '203.0.113.7', :at)")
        .param("id", guestId)
        .param("at", utc(at))
        .update();
  }

  private void participation(UUID userId) {
    jdbc.sql(
            "INSERT INTO room_participation (room_id, user_uid, joined_at)"
                + " VALUES (:room, :user, now())")
        .param("room", r3)
        .param("user", userId)
        .update();
  }

  private void report(UUID reported, UUID reporter, String messageId) {
    jdbc.sql(
            "INSERT INTO chat_report (room_id, message_id, reported_user_id, reporter_user_id, reason)"
                + " VALUES ('r_x', :message, :reported, :reporter, 'SPAM')")
        .param("message", messageId)
        .param("reported", reported)
        .param("reporter", reporter)
        .update();
  }

  private int count(String sql, Object... params) {
    var spec = jdbc.sql(sql);
    for (int i = 0; i < params.length; i++) {
      spec = spec.param(i + 1, params[i]);
    }
    return spec.query(Integer.class).single();
  }

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  @Nested
  @DisplayName("90일 경계")
  class Retention {

    @Test
    @DisplayName("접속 기록은 90일이 지난 행만, 비회원은 마지막 이용부터 90일이 지난 행만 지운다")
    void deletesAcrossTheBoundary() {
      access(OLD, now.minus(Duration.ofDays(91)));
      access(EDGE_IN, now.minus(Duration.ofDays(90)).minus(Duration.ofMinutes(1)));
      access(EDGE_IN, now.minus(Duration.ofDays(90)).plus(Duration.ofMinutes(1)));

      purges.purge(now);

      assertThat(count("SELECT count(*) FROM guest_access WHERE guest_uid = ?", OLD)).isZero();
      assertThat(count("SELECT count(*) FROM guest_access WHERE guest_uid = ?", EDGE_IN))
          .isEqualTo(1);
      assertThat(jdbc.sql("SELECT guest_uid FROM guest").query(UUID.class).list())
          .containsExactly(EDGE_IN);
    }
  }

  @Nested
  @DisplayName("같이보기 기록")
  class Records {

    @Test
    @DisplayName("지울 비회원의 참여는 지우고 기한 안의 비회원·회원의 참여는 그대로다")
    void erasesRoomRecords() {
      participation(OLD);
      participation(MEMBER);
      participation(EDGE_IN);

      purges.purge(now);

      assertThat(count("SELECT count(*) FROM room_participation WHERE user_uid = ?", OLD)).isZero();
      assertThat(count("SELECT count(*) FROM room_participation WHERE user_uid = ?", EDGE_IN))
          .isEqualTo(1);
      assertThat(count("SELECT count(*) FROM room_participation WHERE user_uid = ?", MEMBER))
          .isEqualTo(1);
    }

    @Test
    @DisplayName("신고는 행을 남기고 비회원 번호만 줄마다 다른 익명 번호로 바꾸며, 클린챗 설정과 그 번호를 차단한 행은 지운다")
    void erasesChatAndBlockRecords() {
      report(MEMBER, OLD, "m_1");
      report(OLD, MEMBER, "m_2");
      report(EDGE_IN, MEMBER, "m_3");
      // 두 비회원이 같은 메시지를 신고했다 — 익명 번호가 줄마다 달라 (메시지, 신고한 사람) 유일 제약에 걸리지 않는다.
      report(MEMBER, OLD, "m_5");
      report(MEMBER, EDGE_OUT, "m_5");
      jdbc.sql(
              "INSERT INTO chat_user_setting (user_id, cleanbot_enabled, updated_at)"
                  + " VALUES (:old, true, now()), (:member, true, now())")
          .param("old", OLD)
          .param("member", MEMBER)
          .update();
      jdbc.sql(
              "INSERT INTO user_block (blocker_user_id, blocked_user_id)"
                  + " VALUES (:member, :old), (:member, :edge)")
          .param("member", MEMBER)
          .param("old", OLD)
          .param("edge", EDGE_IN)
          .update();

      purges.purge(now);

      assertThat(count("SELECT count(*) FROM chat_report")).isEqualTo(5);
      assertThat(
              jdbc.sql(
                      "SELECT reporter_user_id FROM chat_report WHERE message_id IN ('m_1', 'm_5')")
                  .query(UUID.class)
                  .list())
          .hasSize(3)
          .allMatch(GuestPurgeIntegrationTest::anonymized)
          .doesNotHaveDuplicates();
      assertThat(
              jdbc.sql(
                      "SELECT reported_user_id FROM chat_report WHERE message_id IN ('m_1', 'm_5')")
                  .query(UUID.class)
                  .list())
          .containsOnly(MEMBER);
      assertThat(
              jdbc.sql(
                      "SELECT reporter_user_id, reported_user_id FROM chat_report WHERE message_id = 'm_2'")
                  .query(
                      (rs, i) -> List.of(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)))
                  .single())
          .satisfies(
              row -> {
                assertThat(row.get(0)).isEqualTo(MEMBER);
                assertThat(anonymized(row.get(1))).isTrue();
              });
      assertThat(
              jdbc.sql("SELECT reported_user_id FROM chat_report WHERE message_id = 'm_3'")
                  .query(UUID.class)
                  .single())
          .isEqualTo(EDGE_IN);
      assertThat(jdbc.sql("SELECT user_id FROM chat_user_setting").query(UUID.class).list())
          .containsExactly(MEMBER);
      assertThat(
              jdbc.sql("SELECT blocked_user_id FROM user_block WHERE blocker_user_id = :member")
                  .param("member", MEMBER)
                  .query(UUID.class)
                  .list())
          .containsExactly(EDGE_IN);
    }

    @Test
    @DisplayName("비회원 표에 없는 번호(회원)의 기록은 오래돼도 지우지 않는다")
    void leavesMemberRecords() {
      participation(MEMBER);
      report(U1, MEMBER, "m_4");
      int participations =
          count("SELECT count(*) FROM room_participation WHERE user_uid = ?", MEMBER);

      purges.purge(now.plus(Duration.ofDays(3650)));

      assertThat(count("SELECT count(*) FROM room_participation WHERE user_uid = ?", MEMBER))
          .isEqualTo(participations);
      assertThat(count("SELECT count(*) FROM chat_report WHERE reporter_user_id = ?", MEMBER))
          .isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("하루 한 번")
  class OncePerDay {

    private static final String RUN_KEY = "cowatch:guest-purge:running";

    private String doneKey() {
      return "cowatch:guest-purge:done:" + LocalDate.ofInstant(Instant.now(), ZoneOffset.UTC);
    }

    @Test
    @DisplayName("성공한 회차는 그날의 완료 표지를 남기고 실행 잠금을 푼다 — 그날 다음 시도는 하지 않는다")
    void marksDayDoneAfterSuccess() {
      assertThat(job.purgeOnce()).isTrue();

      assertThat(redis.hasKey(doneKey())).isTrue();
      assertThat(redis.hasKey(RUN_KEY)).isFalse();
      assertThat(job.purgeOnce()).isFalse();
    }

    @Test
    @DisplayName("두 대가 동시에 시도해도 한 대만 정리한다")
    void runsOnceAcrossInstances() throws Exception {
      CountDownLatch start = new CountDownLatch(1);
      Callable<Boolean> attempt =
          () -> {
            start.await();
            return job.purgeOnce();
          };
      ExecutorService side = Executors.newFixedThreadPool(2);
      try {
        Future<Boolean> first = side.submit(attempt);
        Future<Boolean> second = side.submit(attempt);
        start.countDown();

        assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(true, false);
      } finally {
        side.shutdownNow();
      }
    }

    @Test
    @DisplayName("정리가 실패한 회차는 완료 표지 없이 실행 잠금을 풀어 다음 시도가 이어받는다")
    void releasesRunLockOnFailure() {
      doThrow(new IllegalStateException("db down")).when(purges).purge(any());

      assertThat(job.purgeOnce()).isTrue();

      assertThat(redis.hasKey(RUN_KEY)).isFalse();
      assertThat(redis.hasKey(doneKey())).isFalse();
    }

    @Test
    @DisplayName("도중에 죽은 대의 실행 잠금만 남아 있어도, 그 수명이 지나면 같은 날 다시 돈다")
    void recoversSameDayAfterCrash() {
      redis.opsForValue().set(RUN_KEY, "crashed", Duration.ofSeconds(1));

      assertThat(job.purgeOnce()).isFalse();

      Awaitility.await()
          .atMost(Duration.ofSeconds(5))
          .until(() -> !Boolean.TRUE.equals(redis.hasKey(RUN_KEY)));
      assertThat(job.purgeOnce()).isTrue();
      assertThat(redis.hasKey(doneKey())).isTrue();
    }
  }

  /** 익명 번호 꼴 — 앞 64비트 {@code 00000000-0000-8000}, RFC 변형. */
  private static boolean anonymized(UUID id) {
    return id != null
        && id.getMostSignificantBits() == 0x0000_0000_0000_8000L
        && (id.getLeastSignificantBits() & 0xC000_0000_0000_0000L) == 0x8000_0000_0000_0000L;
  }
}
