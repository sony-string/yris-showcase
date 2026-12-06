package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 방 행의 조건부 쓰기와 다시 읽기, 참여 기록 upsert — 한 문장씩이라 JPA가 아니라 {@link JdbcClient}로 한다.
 *
 * <p>JPA 수정 쿼리는 {@code RETURNING} 값을 받지 못하고, 다시 읽기가 영속성 문맥에 남은 옛 값을 볼 수 있다. 여기 쿼리는 쿼리 시간 제한 ({@code
 * spring.jdbc.template.query-timeout})을 탄다.
 */
@Repository
public class RoomRowRepository {

  private static final String SELECT_ROW =
      """
      SELECT id, room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
             end_cowatch_episode_id, host_uid, host_version, status, end_reason, created_at, ended_at,
             created_by_system, provider
        FROM room
       WHERE room_uid = :roomUid
      """;

  private final JdbcClient jdbcClient;

  public RoomRowRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /** 방 행을 영속성 문맥을 거치지 않고 읽는다. */
  public Optional<RoomRow> find(UUID roomUid) {
    return jdbcClient
        .sql(SELECT_ROW)
        .param("roomUid", roomUid)
        .query(RoomRowRepository::row)
        .optional();
  }

  /**
   * 열린 방만 끝낸다.
   *
   * @return 바꾼 행 수 — 0이면 없거나 이미 끝난 방
   */
  public int endIfLive(UUID roomUid, String reason, Instant at) {
    return jdbcClient
        .sql(
            """
            UPDATE room
               SET status = 'ENDED', end_reason = :reason, ended_at = :at, updated_at = :at
             WHERE room_uid = :roomUid AND status = 'LIVE'
            """)
        .param("reason", reason)
        .param("at", utc(at))
        .param("roomUid", roomUid)
        .update();
  }

  /**
   * 열린 방이고, 대상이 지금 방장이 아니고, 지금 방장 버전이 기대값과 같을 때만 방장을 바꾸고 버전을 1 올린다.
   *
   * @return 올린 버전. 조건이 하나라도 어긋나 바꾸지 않았으면 빈 값
   */
  public Optional<Long> changeHostIfExpected(
      UUID roomUid, UUID newHostUid, long expectedHostVersion, Instant at) {
    return jdbcClient
        .sql(
            """
            UPDATE room
               SET host_uid = :newHost, host_version = host_version + 1, updated_at = :at
             WHERE room_uid = :roomUid AND status = 'LIVE'
               AND host_uid <> :newHost AND host_version = :expected
            RETURNING host_version
            """)
        .param("newHost", newHostUid)
        .param("at", utc(at))
        .param("roomUid", roomUid)
        .param("expected", expectedHostVersion)
        .query(Long.class)
        .optional();
  }

  /**
   * 사람 단위 트랜잭션 잠금 — 그 사용자를 방장으로 만드는 쓰기(방 생성·방장 교체)를 줄 세운다. 커밋·롤백 때 풀린다.
   *
   * <p>트랜잭션 안에서만 부른다. 다른 사람끼리는 기다리지 않는다(해시가 겹치면 잠깐 기다릴 뿐 결과는 같다).
   */
  public void lockHost(UUID userUid) {
    jdbcClient
        .sql(
            "SELECT 1 FROM pg_advisory_xact_lock(hashtextextended('cowatch.room-host:' || CAST(:userUid AS text), 0))")
        .param("userUid", userUid)
        .query(Integer.class)
        .single();
  }

  /** 사용자가 방장인 열린 방 수 — 위임받은 방도 센다. */
  public long countLiveHosted(UUID userUid) {
    return jdbcClient
        .sql("SELECT count(*) FROM room WHERE status = 'LIVE' AND host_uid = :userUid")
        .param("userUid", userUid)
        .query(Long.class)
        .single();
  }

  /**
   * 사용자들 중 이 방이 아닌 열린 방의 방장 — 위임 후보 거르기.
   *
   * @param roomUid 위임하려는 방 — 그 방의 방장은 세지 않는다
   */
  public Set<UUID> liveHostsAmong(UUID roomUid, Collection<UUID> userUids) {
    if (userUids.isEmpty()) {
      return Set.of();
    }
    return Set.copyOf(
        jdbcClient
            .sql(
                """
                SELECT DISTINCT host_uid FROM room
                 WHERE status = 'LIVE' AND host_uid IN (:userUids) AND room_uid <> :roomUid
                """)
            .param("userUids", userUids)
            .param("roomUid", roomUid)
            .query(UUID.class)
            .list());
  }

  /** 사용자가 이 방이 아닌 열린 방의 방장인지. */
  public boolean hostsLiveRoomOtherThan(UUID userUid, UUID roomUid) {
    return jdbcClient
        .sql(
            """
            SELECT EXISTS (
              SELECT 1 FROM room
               WHERE status = 'LIVE' AND host_uid = :userUid AND room_uid <> :roomUid)
            """)
        .param("userUid", userUid)
        .param("roomUid", roomUid)
        .query(Boolean.class)
        .single();
  }

  /**
   * 비번방의 입장 코드 해시 — 복구가 Redis 방 상태에 다시 넣을 때만 읽는다.
   *
   * @return 방이 없거나 공개방이면 빈 값
   */
  public Optional<String> joinCodeHash(UUID roomUid) {
    return jdbcClient
        .sql("SELECT join_code_hash FROM room WHERE room_uid = :roomUid")
        .param("roomUid", roomUid)
        .query(String.class)
        .optional();
  }

  /**
   * 참여 행을 쓴다 — 없으면 넣고, 있으면 입장 시각을 둘 중 이른 값으로 남긴다. 강퇴 칸은 건드리지 않는다.
   *
   * <p>강퇴 기록이 참여 기록보다 먼저 행을 만든 경우를 바로잡는다. 같은 기록을 두 번 반영해도 결과가 같다.
   *
   * @return 쓴 행 수 — 0이면 방 행이 없다
   */
  public int upsertParticipation(UUID roomUid, UUID userUid, Instant joinedAt) {
    return jdbcClient
        .sql(
            """
            INSERT INTO room_participation (room_id, user_uid, joined_at)
            SELECT id, :userUid, :joinedAt FROM room WHERE room_uid = :roomUid
            ON CONFLICT (room_id, user_uid)
            DO UPDATE SET joined_at = LEAST(room_participation.joined_at, EXCLUDED.joined_at)
            """)
        .param("userUid", userUid)
        .param("joinedAt", utc(joinedAt))
        .param("roomUid", roomUid)
        .update();
  }

  /**
   * 참여 행에 강퇴를 쓴다 — 행이 없으면 입장 시각을 강퇴 시각으로 넣고, 있으면 강퇴 칸이 비었을 때만 채운다.
   *
   * <p>첫 강퇴의 시각·실행자는 바뀌지 않는다(두 칸은 제약상 함께 채워진다). 뒤늦게 도착한 입장 기록은 더 이른 입장 시각으로 바로잡는다. 같은 기록을 두 번 반영해도
   * 결과가 같다.
   *
   * @return 쓴 행 수 — 충돌하면 늘 한 행이 갱신되므로 0이면 방 행이 없다
   */
  public int kickParticipation(UUID roomUid, UUID userUid, UUID kickedBy, Instant kickedAt) {
    return jdbcClient
        .sql(
            """
            INSERT INTO room_participation (room_id, user_uid, joined_at, kicked_at, kicked_by)
            SELECT id, :userUid, :kickedAt, :kickedAt, :kickedBy FROM room WHERE room_uid = :roomUid
            ON CONFLICT (room_id, user_uid)
            DO UPDATE SET kicked_at = COALESCE(room_participation.kicked_at, EXCLUDED.kicked_at),
                          kicked_by = COALESCE(room_participation.kicked_by, EXCLUDED.kicked_by)
            """)
        .param("userUid", userUid)
        .param("kickedAt", utc(kickedAt))
        .param("kickedBy", kickedBy)
        .param("roomUid", roomUid)
        .update();
  }

  /** 열린 방 전부의 ID·생성 시각 — 열린 방 부분 인덱스를 탄다. */
  public List<LiveRoomRef> findLive() {
    return jdbcClient
        .sql("SELECT room_uid, created_at FROM room WHERE status = 'LIVE'")
        .query(
            (rs, rowNum) ->
                new LiveRoomRef(rs.getObject("room_uid", UUID.class), instant(rs, "created_at")))
        .list();
  }

  /**
   * 열린 방 수를 봇이 연 방과 그 밖으로 나눠 센다 — 열린 방 게이지의 원천이다. 상태는 바인딩이 아니라 글자 그대로 써 열린 방 부분 인덱스를 탄다.
   *
   * @return 두 수. 그 묶음의 열린 방이 없으면 0
   */
  public LiveRoomCounts countLiveBySystem() {
    Map<Boolean, Long> rooms =
        jdbcClient
            .sql(
                """
            SELECT created_by_system, count(*) AS rooms
              FROM room
             WHERE status = 'LIVE'
             GROUP BY created_by_system
            """)
            .query(
                (rs, rowNum) -> Map.entry(rs.getBoolean("created_by_system"), rs.getLong("rooms")))
            .list()
            .stream()
            .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    return new LiveRoomCounts(rooms.getOrDefault(true, 0L), rooms.getOrDefault(false, 0L));
  }

  /**
   * 방들의 종료 상태를 다시 읽는다 — 없는 방은 결과에서 빠진다.
   *
   * @param roomUids 대외 방 ID
   */
  public List<RoomEndState> findEndStates(Collection<UUID> roomUids) {
    if (roomUids.isEmpty()) {
      return List.of();
    }
    return jdbcClient
        .sql(
            """
            SELECT room_uid, status, ended_at, end_reason, cowatch_title_id, visibility
              FROM room
             WHERE room_uid IN (:roomUids)
            """)
        .param("roomUids", roomUids)
        .query(
            (rs, rowNum) ->
                new RoomEndState(
                    rs.getObject("room_uid", UUID.class),
                    RoomStatus.valueOf(rs.getString("status")),
                    instant(rs, "ended_at"),
                    rs.getString("end_reason"),
                    rs.getLong("cowatch_title_id"),
                    RoomVisibility.valueOf(rs.getString("visibility"))))
        .list();
  }

  private static RoomRow row(ResultSet rs, int rowNum) throws SQLException {
    return new RoomRow(
        rs.getLong("id"),
        rs.getObject("room_uid", UUID.class),
        rs.getString("title"),
        RoomVisibility.valueOf(rs.getString("visibility")),
        rs.getLong("cowatch_title_id"),
        rs.getLong("start_cowatch_episode_id"),
        rs.getLong("end_cowatch_episode_id"),
        rs.getObject("host_uid", UUID.class),
        rs.getLong("host_version"),
        RoomStatus.valueOf(rs.getString("status")),
        rs.getString("end_reason"),
        instant(rs, "created_at"),
        instant(rs, "ended_at"),
        rs.getBoolean("created_by_system"),
        OttProvider.valueOf(rs.getString("provider")));
  }

  /** 시각은 오프셋을 붙여 보낸다 — 드라이버가 JVM 기본 시간대로 해석할 여지를 없앤다. */
  static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }
}
