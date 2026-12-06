package com.yris.cowatch.schedule;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 편성표 표(V21)의 제약 — 겹침 배제·맞닿기 허용·회원 주 유일·운영 편성(NULL)·취소된 행 빼기·끝 > 시작·길이 3시간·30분 단위·주 시작 값·기본 시각.
 *
 * <p>Flyway가 적재한 공유 컨테이너의 {@code yris_cowatch} 위에서 돈다. 테스트마다 트랜잭션이 롤백된다. 위반은 세이브포인트로 되감아 한 테스트에서 위반
 * 뒤의 성공까지 이어 본다({@code CatalogTableConstraintsTest}와 같은 방식).
 */
@PostgresDataJpaTest
class ScheduleSlotTableTest {

  private static final String UNIQUE = "23505";
  private static final String CHECK = "23514";
  private static final String EXCLUSION = "23P01";

  private static final UUID MEMBER = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID OTHER = UUID.fromString("00000000-0000-7000-8000-000000000002");

  /** 2026-10-26(월) 00:00 KST. */
  private static final Instant WEEK = Instant.parse("2026-10-25T15:00:00Z");

  /** 수 21:00 KST. */
  private static final Instant NINE_PM = Instant.parse("2026-10-28T12:00:00Z");

  /** 30분. */
  private static final long HALF_HOUR = 1800;

  /** 목 21:00 KST — 같은 주 다음 날. */
  private static final Instant NEXT_DAY = NINE_PM.plusSeconds(86_400);

  @Autowired private DataSource dataSource;

  private JdbcTemplate jdbc;
  private long title;
  private long episode;

  /** 위반한 SQLSTATE와 제약 이름. 성공이면 둘 다 null. */
  private record Outcome(String sqlState, String constraint) {
    static final Outcome OK = new Outcome(null, null);
  }

  @BeforeEach
  void setUp() {
    jdbc = new JdbcTemplate(dataSource);
    jdbc.update("DELETE FROM schedule_slot");
    title =
        jdbc.queryForObject(
            "INSERT INTO cowatch_title (tmdb_id) VALUES (-380001) RETURNING id", Long.class);
    episode =
        jdbc.queryForObject(
            """
            INSERT INTO cowatch_episode (cowatch_title_id, season_number, episode_number,
                                         cumulative_number, tmdb_season_number,
                                         tmdb_episode_number, auto_season_number,
                                         auto_episode_number)
            VALUES (?, 1, 1, 1, 1, 1, 1, 1) RETURNING id
            """,
            Long.class,
            title);
  }

  /** 이번 주(10-26 월) 편성 한 행을 넣는다. */
  private Outcome insert(UUID scheduledBy, Instant startsAt, Instant endsAt) {
    return insert(UUID.randomUUID(), WEEK, scheduledBy, startsAt, endsAt);
  }

  private Outcome insert(
      UUID id, Instant weekStart, UUID scheduledBy, Instant startsAt, Instant endsAt) {
    return attempt(
        """
        INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                   start_cowatch_episode_id, end_cowatch_episode_id, scheduled_by,
                                   room_uid, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, NULL, now(), now())
        """,
        id,
        utc(weekStart),
        utc(startsAt),
        utc(endsAt),
        title,
        episode,
        episode,
        scheduledBy);
  }

  private void cancel(UUID id) {
    assertThat(jdbc.update("UPDATE schedule_slot SET cancelled_at = now() WHERE id = ?", id))
        .isEqualTo(1);
  }

  /** 문장 하나를 세이브포인트로 감싸 돌린다 — 실패해도 테스트 트랜잭션을 이어 쓴다. */
  private Outcome attempt(String statement, Object... args) {
    jdbc.execute("SAVEPOINT probe");
    try {
      jdbc.update(statement, args);
      jdbc.execute("RELEASE SAVEPOINT probe");
      return Outcome.OK;
    } catch (DataAccessException e) {
      jdbc.execute("ROLLBACK TO SAVEPOINT probe");
      Throwable cause = e;
      while (cause != null && !(cause instanceof SQLException)) {
        cause = cause.getCause();
      }
      if (!(cause instanceof SQLException sql)) {
        throw e;
      }
      String constraint =
          sql instanceof PSQLException psql && psql.getServerErrorMessage() != null
              ? psql.getServerErrorMessage().getConstraint()
              : null;
      return new Outcome(sql.getSQLState(), constraint);
    }
  }

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  @Test
  @DisplayName("다른 편성과 1초라도 겹치면 겹침 배제 제약(23P01)이 막는다 — 다른 회원·운영 편성이어도 같다")
  void rejectsOverlap() {
    assertThat(insert(MEMBER, NINE_PM, NINE_PM.plusSeconds(HALF_HOUR + 1))).isEqualTo(Outcome.OK);

    Outcome expected = new Outcome(EXCLUSION, "ex_schedule_slot_overlap");
    assertThat(insert(OTHER, NINE_PM.plusSeconds(HALF_HOUR), NINE_PM.plusSeconds(7200)))
        .as("앞 편성 끝 1초 전에 시작")
        .isEqualTo(expected);
    assertThat(insert(null, NINE_PM.minusSeconds(HALF_HOUR), NINE_PM.plusSeconds(1)))
        .as("시작 1초 뒤에 끝남")
        .isEqualTo(expected);
    assertThat(insert(null, NINE_PM, NINE_PM.plusSeconds(60))).as("안에 들어감").isEqualTo(expected);
  }

  @Test
  @DisplayName("끝 시각과 다음 시작 시각이 같으면 겹침이 아니다 — 앞뒤로 맞닿은 편성은 들어간다")
  void allowsBackToBack() {
    assertThat(insert(MEMBER, NINE_PM, NINE_PM.plusSeconds(3600))).isEqualTo(Outcome.OK);

    assertThat(insert(OTHER, NINE_PM.plusSeconds(3600), NINE_PM.plusSeconds(7200)))
        .isEqualTo(Outcome.OK);
    assertThat(insert(null, NINE_PM.minusSeconds(HALF_HOUR), NINE_PM)).isEqualTo(Outcome.OK);
  }

  @Test
  @DisplayName("한 회원은 한 주에 1개 — 같은 주의 두 번째는 시간이 안 겹쳐도 유일 색인(23505)이 막는다")
  void allowsOneSlotPerMemberPerWeek() {
    assertThat(insert(MEMBER, NINE_PM, NINE_PM.plusSeconds(3600))).isEqualTo(Outcome.OK);

    assertThat(insert(MEMBER, NEXT_DAY, NEXT_DAY.plusSeconds(3600)))
        .isEqualTo(new Outcome(UNIQUE, "uk_schedule_slot_member_week"));
    assertThat(insert(OTHER, NEXT_DAY, NEXT_DAY.plusSeconds(3600)))
        .as("다른 회원")
        .isEqualTo(Outcome.OK);
  }

  @Test
  @DisplayName("운영 편성(편성한 회원 NULL)끼리는 같은 주에 여럿이어도 부딪치지 않는다")
  void allowsManyOperatorSlots() {
    assertThat(insert(null, NINE_PM, NINE_PM.plusSeconds(3600))).isEqualTo(Outcome.OK);
    assertThat(insert(null, NINE_PM.plusSeconds(3600), NINE_PM.plusSeconds(7200)))
        .isEqualTo(Outcome.OK);
    assertThat(insert(null, NEXT_DAY, NEXT_DAY.plusSeconds(3600))).isEqualTo(Outcome.OK);
  }

  @Test
  @DisplayName("취소된 편성은 겹침 배제에 들지 않는다 — 같은 시간에 새 편성이 들어가고, 취소된 행끼리도 겹쳐 남는다")
  void cancelledSlotDoesNotBlockOverlap() {
    UUID first = UUID.randomUUID();
    assertThat(insert(first, WEEK, MEMBER, NINE_PM, NINE_PM.plusSeconds(3600)))
        .isEqualTo(Outcome.OK);
    cancel(first);

    UUID second = UUID.randomUUID();
    assertThat(insert(second, WEEK, OTHER, NINE_PM, NINE_PM.plusSeconds(3600)))
        .as("취소된 편성과 같은 시간")
        .isEqualTo(Outcome.OK);
    cancel(second);
    assertThat(insert(null, NINE_PM.plusSeconds(HALF_HOUR), NINE_PM.plusSeconds(7200)))
        .as("취소된 두 편성과 겹치는 운영 편성")
        .isEqualTo(Outcome.OK);
    assertThat(insert(null, NINE_PM, NINE_PM.plusSeconds(HALF_HOUR + 1)))
        .as("살아 있는 편성과는 여전히 겹침")
        .isEqualTo(new Outcome(EXCLUSION, "ex_schedule_slot_overlap"));
  }

  @Test
  @DisplayName("취소된 편성은 회원 주 1개에 들지 않는다 — 취소하면 그 주에 다시 넣을 수 있다")
  void cancelledSlotFreesMemberWeek() {
    UUID first = UUID.randomUUID();
    assertThat(insert(first, WEEK, MEMBER, NINE_PM, NINE_PM.plusSeconds(3600)))
        .isEqualTo(Outcome.OK);
    cancel(first);

    assertThat(insert(MEMBER, NEXT_DAY, NEXT_DAY.plusSeconds(3600))).isEqualTo(Outcome.OK);
    assertThat(insert(MEMBER, NEXT_DAY.plusSeconds(7200), NEXT_DAY.plusSeconds(9000)))
        .as("살아 있는 편성이 다시 하나")
        .isEqualTo(new Outcome(UNIQUE, "uk_schedule_slot_member_week"));
  }

  @Test
  @DisplayName("끝 시각은 시작 시각보다 뒤여야 하고 길이는 3시간까지다(23514) — 정확히 3시간은 들어간다")
  void requiresEndAfterStartWithinThreeHours() {
    Outcome expected = new Outcome(CHECK, "ck_schedule_slot_time");
    assertThat(insert(MEMBER, NINE_PM, NINE_PM)).isEqualTo(expected);
    assertThat(insert(MEMBER, NINE_PM, NINE_PM.minusSeconds(1))).isEqualTo(expected);
    assertThat(insert(MEMBER, NINE_PM, NINE_PM.plusSeconds(10_801)))
        .as("3시간 1초")
        .isEqualTo(expected);
    assertThat(insert(MEMBER, NINE_PM, NINE_PM.plusSeconds(10_800)))
        .as("정확히 3시간")
        .isEqualTo(Outcome.OK);
  }

  @Test
  @DisplayName("시작 시각은 30분 단위여야 한다(23514) — 분·초·초 아래 어느 하나라도 어긋나면 막는다")
  void requiresHalfHourStart() {
    Outcome expected = new Outcome(CHECK, "ck_schedule_slot_half_hour");
    assertThat(insert(MEMBER, NINE_PM.plusSeconds(900), NINE_PM.plusSeconds(3600)))
        .as(":15")
        .isEqualTo(expected);
    assertThat(insert(MEMBER, NINE_PM.plusSeconds(1), NINE_PM.plusSeconds(3600)))
        .as("1초")
        .isEqualTo(expected);
    assertThat(insert(MEMBER, NINE_PM.plusMillis(1), NINE_PM.plusSeconds(3600)))
        .as("1ms")
        .isEqualTo(expected);
    assertThat(insert(MEMBER, NINE_PM.plusSeconds(HALF_HOUR), NINE_PM.plusSeconds(3600)))
        .as(":30")
        .isEqualTo(Outcome.OK);
  }

  @Test
  @DisplayName("주 시작 값은 시작 시각의 KST 주 월 00:00이어야 한다(23514) — 일 23:30 KST는 앞 주, 월 00:00 KST부터 새 주")
  void requiresKstWeekStart() {
    Outcome expected = new Outcome(CHECK, "ck_schedule_slot_week_start");
    Instant sundayLate = Instant.parse("2026-11-01T14:30:00Z");
    Instant nextMonday = Instant.parse("2026-11-01T15:00:00Z");

    assertThat(insert(UUID.randomUUID(), nextMonday, null, sundayLate, sundayLate.plusSeconds(60)))
        .as("일 23:30 KST에 다음 주 월요일")
        .isEqualTo(expected);
    assertThat(insert(UUID.randomUUID(), WEEK, null, nextMonday, nextMonday.plusSeconds(60)))
        .as("월 00:00 KST에 앞 주 월요일")
        .isEqualTo(expected);
    assertThat(
            insert(
                UUID.randomUUID(),
                Instant.parse("2026-10-26T00:00:00Z"),
                null,
                NINE_PM,
                NINE_PM.plusSeconds(60)))
        .as("UTC 월 00:00")
        .isEqualTo(expected);

    assertThat(insert(UUID.randomUUID(), WEEK, null, sundayLate, sundayLate.plusSeconds(60)))
        .isEqualTo(Outcome.OK);
    assertThat(insert(UUID.randomUUID(), nextMonday, null, nextMonday, nextMonday.plusSeconds(60)))
        .isEqualTo(Outcome.OK);
  }

  @Test
  @DisplayName("만든·고친 시각은 빼고 넣으면 now()로 채운다 — 어드민이 넣는 꼴")
  void defaultsTimestamps() {
    UUID id = UUID.randomUUID();
    assertThat(
            attempt(
                """
                INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                           start_cowatch_episode_id, end_cowatch_episode_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """,
                id,
                utc(WEEK),
                utc(NINE_PM),
                utc(NINE_PM.plusSeconds(3600)),
                title,
                episode,
                episode))
        .isEqualTo(Outcome.OK);

    assertThat(
            jdbc.queryForObject(
                """
                SELECT created_at = now() AND updated_at = now() AND cancelled_at IS NULL
                  FROM schedule_slot WHERE id = ?
                """,
                Boolean.class,
                id))
        .isTrue();
  }

  @Test
  @DisplayName("작품·회차는 같이보기 표의 행을 가리켜야 한다(외래키 23503)")
  void requiresCatalogRows() {
    String sql =
        """
        INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                   start_cowatch_episode_id, end_cowatch_episode_id,
                                   created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, ?, now(), now())
        """;
    assertThat(
            attempt(
                    sql,
                    UUID.randomUUID(),
                    utc(WEEK),
                    utc(NINE_PM),
                    utc(NINE_PM.plusSeconds(60)),
                    -1L,
                    episode,
                    episode)
                .sqlState())
        .as("없는 작품")
        .isEqualTo("23503");
    assertThat(
            attempt(
                    sql,
                    UUID.randomUUID(),
                    utc(WEEK),
                    utc(NINE_PM),
                    utc(NINE_PM.plusSeconds(60)),
                    title,
                    episode,
                    -1L)
                .sqlState())
        .as("없는 끝 회차")
        .isEqualTo("23503");
  }
}
