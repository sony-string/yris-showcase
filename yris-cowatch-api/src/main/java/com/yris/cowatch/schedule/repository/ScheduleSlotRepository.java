package com.yris.cowatch.schedule.repository;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 편성표 행 읽기·쓰기 — 한 문장씩이라 JPA가 아니라 {@link JdbcClient}로 한다.
 *
 * <p>취소된 편성({@code cancelled_at}이 찬 행)은 어디에도 없는 것으로 본다 — 모든 읽기·확인·잠금 조회가 취소 안 된 행만 고른다(편성표 계약
 * 「규칙」).
 *
 * <p>이번 주 조회는 이어진 방의 상태를 방 표에서 바로 붙인다(방 도메인 빈을 부르지 않는다 — 방이 편성을 부르므로 거꾸로 부르면 빈 순환이 된다). 러닝타임의 TMDB
 * 분은 작품 조회 계약에 없어서 회차 표에서 바로 읽는다. 여기 쿼리는 쿼리 시간 제한({@code spring.jdbc.template.query-timeout})을 탄다.
 */
@Repository
public class ScheduleSlotRepository {

  /** 겹침 배제 제약 위반 — 다른 편성과 시간이 겹친다. */
  private static final String EXCLUSION_VIOLATION = "23P01";

  /**
   * 유일 색인 위반 — 회원·주 유일({@code uk_schedule_slot_member_week}). 편성 ID는 UUID v7이라 기본 키 충돌은 셈에 넣지 않는다.
   */
  private static final String UNIQUE_VIOLATION = "23505";

  /** 교착 — 겹치는 두 행을 동시에 넣으면 배제 제약 검사가 서로를 기다린다. */
  private static final String DEADLOCK = "40P01";

  /** 교착으로 끊긴 넣기를 몇 번까지 해 보는지(처음 포함). */
  private static final int INSERT_ATTEMPTS = 3;

  private static final String SLOT_COLUMNS =
      """
      s.id, s.week_start, s.starts_at, s.ends_at, s.cowatch_title_id, s.start_cowatch_episode_id,
      s.end_cowatch_episode_id, s.scheduled_by, s.room_uid, s.discord_event_id, s.provider
      """;

  /** 편성 칸 + 이어진 방의 상태·종료 사유 — {@code room r}을 왼쪽 조인한 쿼리에서 쓴다. */
  private static final String SLOT_WITH_ROOM_COLUMNS =
      SLOT_COLUMNS + ", r.status AS room_status, r.end_reason AS room_end_reason";

  private final JdbcClient jdbcClient;

  public ScheduleSlotRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /**
   * 이번 주 편성을 시작 시각 순으로 — 이번 주에 시작했거나, 지난 주에 시작해 아직 안 끝난 편성이다. 다음 주에 시작하는 편성과 취소된 편성은 빠진다.
   *
   * @param weekStart 이번 주 월 00:00 KST
   * @param weekEnd 다음 주 월 00:00 KST
   * @param now 지금 — 지난 주 편성이 아직 안 끝났는지 본다
   */
  public List<WeekSlot> findWeek(Instant weekStart, Instant weekEnd, Instant now) {
    return jdbcClient
        .sql(
            "SELECT "
                + SLOT_WITH_ROOM_COLUMNS
                + """
                  FROM schedule_slot s
                  LEFT JOIN room r ON r.room_uid = s.room_uid
                 WHERE s.cancelled_at IS NULL
                   AND s.starts_at < :weekEnd
                   AND (s.starts_at >= :weekStart OR s.ends_at > :now)
                 ORDER BY s.starts_at, s.id
                """)
        .param("weekEnd", utc(weekEnd))
        .param("weekStart", utc(weekStart))
        .param("now", utc(now))
        .query(ScheduleSlotRepository::weekSlot)
        .list();
  }

  /** 그 회원이 그 주에 넣은 취소 안 된 편성이 있는지. */
  public boolean existsForMember(UUID scheduledBy, Instant weekStart) {
    return jdbcClient
        .sql(
            """
            SELECT EXISTS (
              SELECT 1 FROM schedule_slot
               WHERE scheduled_by = :scheduledBy AND week_start = :weekStart AND cancelled_at IS NULL)
            """)
        .param("scheduledBy", scheduledBy)
        .param("weekStart", utc(weekStart))
        .query(Boolean.class)
        .single();
  }

  /** {@code [startsAt, endsAt)}와 1초라도 겹치는 취소 안 된 편성이 있는지 — 끝과 시작이 맞닿기만 하면 겹침이 아니다. */
  public boolean overlaps(Instant startsAt, Instant endsAt) {
    return jdbcClient
        .sql(
            """
            SELECT EXISTS (
              SELECT 1 FROM schedule_slot
               WHERE cancelled_at IS NULL
                 AND tstzrange(starts_at, ends_at, '[)') && tstzrange(:startsAt, :endsAt, '[)'))
            """)
        .param("startsAt", utc(startsAt))
        .param("endsAt", utc(endsAt))
        .query(Boolean.class)
        .single();
  }

  /**
   * 회차들의 TMDB 러닝타임(분) — 넷플릭스 러닝타임이 없는 회차만 묻는다.
   *
   * @return 지운 회차와 TMDB 분이 없는 회차는 결과에서 빠진다
   */
  public Map<Long, Integer> tmdbRuntimeMinutes(Collection<Long> cowatchEpisodeIds) {
    if (cowatchEpisodeIds.isEmpty()) {
      return Map.of();
    }
    return jdbcClient
        .sql(
            """
            SELECT id, tmdb_runtime_min FROM cowatch_episode
             WHERE id IN (:ids) AND deleted_at IS NULL AND tmdb_runtime_min IS NOT NULL
            """)
        .param("ids", cowatchEpisodeIds)
        .query((rs, rowNum) -> Map.entry(rs.getLong("id"), rs.getInt("tmdb_runtime_min")))
        .list()
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  /**
   * 편성 행을 넣는다. 겹침·회원 주 한도 위반은 예외가 아니라 결과로 돌려준다 — 미리 확인을 지나친 동시 요청도 같은 오류로 답하게.
   *
   * <p>겹치는 두 행이 동시에 들어오면 배제 제약은 위반(23P01) 대신 교착(40P01)으로 한쪽을 끊을 수 있다 — 두 행이 먼저 들어간 뒤 서로의 커밋을 기다리기
   * 때문이다. 끊긴 쪽은 다시 넣는다. 그때는 이긴 쪽 행이 있어 위반이 확정된다. 몇 번을 다시 해도 교착이면 겹침으로 답한다 — 이 문장의 교착은 겹치는 동시 요청에서만
   * 생긴다.
   *
   * <p>트랜잭션 밖(자동 커밋)에서 부른다. 위반한 문장은 열린 트랜잭션을 중단시켜 다시 넣기도 할 수 없다.
   *
   * @param at 만든 시각 — {@code created_at}·{@code updated_at}
   */
  public SlotInsertOutcome insert(ScheduleSlotRow slot, Instant at) {
    for (int attempt = 1; ; attempt++) {
      try {
        jdbcClient
            .sql(
                """
                INSERT INTO schedule_slot (id, week_start, starts_at, ends_at, cowatch_title_id,
                                           start_cowatch_episode_id, end_cowatch_episode_id,
                                           scheduled_by, room_uid, created_at, updated_at,
                                           provider)
                VALUES (:id, :weekStart, :startsAt, :endsAt, :cowatchTitleId, :start, :end,
                        :scheduledBy, :roomUid, :at, :at, :provider)
                """)
            .param("id", slot.id())
            .param("weekStart", utc(slot.weekStart()))
            .param("startsAt", utc(slot.startsAt()))
            .param("endsAt", utc(slot.endsAt()))
            .param("cowatchTitleId", slot.cowatchTitleId())
            .param("start", slot.startCowatchEpisodeId())
            .param("end", slot.endCowatchEpisodeId())
            .param("scheduledBy", slot.scheduledBy())
            .param("roomUid", slot.roomUid())
            .param("at", utc(at))
            .param("provider", slot.provider().name())
            .update();
        return SlotInsertOutcome.INSERTED;
      } catch (DataAccessException e) {
        String sqlState = sqlState(e);
        if (EXCLUSION_VIOLATION.equals(sqlState)) {
          return SlotInsertOutcome.OVERLAP;
        }
        if (UNIQUE_VIOLATION.equals(sqlState)) {
          return SlotInsertOutcome.MEMBER_WEEK_TAKEN;
        }
        if (!DEADLOCK.equals(sqlState)) {
          throw e;
        }
        if (attempt >= INSERT_ATTEMPTS) {
          return SlotInsertOutcome.OVERLAP;
        }
      }
    }
  }

  /**
   * 취소 안 된 편성 행을 잠그고 이어진 방의 상태·종료 사유와 함께 읽는다 — 방 잇기·회원 취소 트랜잭션 안에서만 부른다. 같은 편성으로 동시에 여는 방과 취소는 여기서
   * 줄 선다. 잠그는 것은 편성 행뿐이다(방 행은 잠그지 않는다).
   *
   * <p>앞선 트랜잭션이 이 행을 취소하고 커밋하면 기다리던 쪽은 바뀐 행으로 조건을 다시 봐 빈 값을 받고, 앞선 쪽이 방을 이었으면 이은 방이 실린 행을 받는다.
   *
   * @return 없거나 취소됐으면 빈 값
   */
  public Optional<WeekSlot> findForUpdate(UUID id) {
    return jdbcClient
        .sql(
            "SELECT "
                + SLOT_WITH_ROOM_COLUMNS
                + """
                  FROM schedule_slot s
                  LEFT JOIN room r ON r.room_uid = s.room_uid
                 WHERE s.id = :id
                   AND s.cancelled_at IS NULL
                   FOR UPDATE OF s
                """)
        .param("id", id)
        .query(ScheduleSlotRepository::weekSlot)
        .optional();
  }

  /**
   * 취소 안 된 편성에 방을 잇는다 — 이미 이어진 방이 있으면 새 방으로 바꾼다.
   *
   * @return 바꾼 행 수 — 0이면 편성이 없거나 취소됐다
   */
  public int linkRoom(UUID id, UUID roomUid, Instant at) {
    return jdbcClient
        .sql(
            """
            UPDATE schedule_slot SET room_uid = :roomUid, updated_at = :at
             WHERE id = :id AND cancelled_at IS NULL
            """)
        .param("roomUid", roomUid)
        .param("at", utc(at))
        .param("id", id)
        .update();
  }

  /**
   * 편성을 취소한다 — 행은 지우지 않고 취소 시각을 채운다. 회원 취소 트랜잭션 안에서 {@link #findForUpdate}로 잠근 뒤 부른다.
   *
   * @param at 취소 시각 — {@code cancelled_at}·{@code updated_at}
   * @return 바꾼 행 수 — 0이면 없거나 이미 취소된 편성이다
   */
  public int cancel(UUID id, Instant at) {
    return jdbcClient
        .sql(
            """
            UPDATE schedule_slot SET cancelled_at = :at, updated_at = :at
             WHERE id = :id AND cancelled_at IS NULL
            """)
        .param("at", utc(at))
        .param("id", id)
        .update();
  }

  /**
   * 방이 지금 이어진 취소 안 된 편성의 시작 시각 — 편성이 다른 방으로 옮겨 갔으면 옛 방은 빈 값이다.
   *
   * <p>방 하나는 편성 하나에만 이어지지만, 혹시 둘이면 가장 늦게 시작하는 편성을 고른다.
   */
  public Optional<Instant> startsAtOfRoom(UUID roomUid) {
    return jdbcClient
        .sql(
            """
            SELECT starts_at FROM schedule_slot
             WHERE room_uid = :roomUid AND cancelled_at IS NULL
             ORDER BY starts_at DESC
             LIMIT 1
            """)
        .param("roomUid", roomUid)
        .query((rs, rowNum) -> instant(rs, "starts_at"))
        .optional();
  }

  /**
   * 디스코드 이벤트를 만들 편성 — 취소 안 됐고 이벤트 ID가 없으며 {@code after}보다 뒤에 시작하는 편성을 시작 시각 순으로(SPEC-FDH-404).
   *
   * @param after 지금 + 1분 — 이보다 이르게 시작하는 편성은 이벤트 없이 지나간다
   */
  public List<ScheduleSlotRow> findWithoutDiscordEvent(Instant after) {
    return jdbcClient
        .sql(
            "SELECT "
                + SLOT_COLUMNS
                + """
                  FROM schedule_slot s
                 WHERE s.cancelled_at IS NULL
                   AND s.discord_event_id IS NULL
                   AND s.starts_at > :after
                 ORDER BY s.starts_at, s.id
                """)
        .param("after", utc(after))
        .query(ScheduleSlotRepository::row)
        .list();
  }

  /**
   * 취소됐는데 디스코드 이벤트가 남은 편성 — 시작 시각과 관계없이 모두 고른다(부분 색인 {@code idx_schedule_slot_discord_cancelled}).
   *
   * @return 편성 ID → 이벤트 ID
   */
  public Map<UUID, String> findCancelledWithDiscordEvent() {
    Map<UUID, String> events = new LinkedHashMap<>();
    jdbcClient
        .sql(
            """
            SELECT id, discord_event_id FROM schedule_slot
             WHERE cancelled_at IS NOT NULL AND discord_event_id IS NOT NULL
             ORDER BY id
            """)
        .query(
            rs -> {
              events.put(rs.getObject("id", UUID.class), rs.getString("discord_event_id"));
            });
    return events;
  }

  /**
   * 편성에 디스코드 이벤트 ID를 적는다 — 이미 적힌 행은 건드리지 않는다. 취소 여부는 보지 않는다(그 사이 취소됐으면 다음 회차가 지운다).
   *
   * @return 바꾼 행 수 — 0이면 없거나 이미 적힌 편성이다
   */
  public int recordDiscordEvent(UUID id, String eventId) {
    return jdbcClient
        .sql(
            """
            UPDATE schedule_slot SET discord_event_id = :eventId
             WHERE id = :id AND discord_event_id IS NULL
            """)
        .param("eventId", eventId)
        .param("id", id)
        .update();
  }

  /**
   * 지운 디스코드 이벤트 ID를 비운다 — 그 이벤트 ID가 적힌 행만.
   *
   * @return 바꾼 행 수
   */
  public int clearDiscordEvent(UUID id, String eventId) {
    return jdbcClient
        .sql(
            """
            UPDATE schedule_slot SET discord_event_id = NULL
             WHERE id = :id AND discord_event_id = :eventId
            """)
        .param("id", id)
        .param("eventId", eventId)
        .update();
  }

  private static WeekSlot weekSlot(ResultSet rs, int rowNum) throws SQLException {
    String roomStatus = rs.getString("room_status");
    return new WeekSlot(
        row(rs, rowNum),
        roomStatus == null ? null : RoomStatus.valueOf(roomStatus),
        rs.getString("room_end_reason"));
  }

  private static ScheduleSlotRow row(ResultSet rs, int rowNum) throws SQLException {
    return new ScheduleSlotRow(
        rs.getObject("id", UUID.class),
        instant(rs, "week_start"),
        instant(rs, "starts_at"),
        instant(rs, "ends_at"),
        rs.getLong("cowatch_title_id"),
        rs.getLong("start_cowatch_episode_id"),
        rs.getLong("end_cowatch_episode_id"),
        rs.getObject("scheduled_by", UUID.class),
        rs.getObject("room_uid", UUID.class),
        rs.getString("discord_event_id"),
        OttProvider.valueOf(rs.getString("provider")));
  }

  /** 예외 사슬에서 드라이버의 SQLSTATE를 찾는다. 없으면 null. */
  private static String sqlState(Throwable e) {
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sqlException && sqlException.getSQLState() != null) {
        return sqlException.getSQLState();
      }
    }
    return null;
  }

  /** 시각은 오프셋을 붙여 보낸다 — 드라이버가 JVM 기본 시간대로 해석할 여지를 없앤다. */
  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }
}
