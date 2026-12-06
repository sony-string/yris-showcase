package com.yris.cowatch.room.repository;

import com.yris.cowatch.common.stub.StubFixtures;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 대체 구현의 고정 방 행 — RDS에만 넣는다. Redis는 첫 조회의 복구가 채운다.
 *
 * <p>R1은 열린 공개방(A1 시즌 2 1~12화, 방장 U1, 참여 U1·U2·U3, U4 강퇴), R2는 열린 비번방(A2 시즌 1 1~3화, 방장·참여 U2, 입장 코드
 * 482913), R3는 끝난 공개방이다. 생성 시각은 넣는 시각의 2시간 전, R3 종료 시각은 1시간 전이다 — 로비 대조 작업의 신규 방 유예에 걸리지 않게.
 */
@Repository
@Profile("stub")
public class RoomFixtureRepository {

  /**
   * R2 입장 코드 482913의 BCrypt 해시(코스트 10) — 한 번 계산해 박아 둔 값이다. 기동 때마다 계산하지 않는다(대조 비용이 드는 해시를 부트스트랩에서
   * 치르지 않게).
   */
  static final String R2_JOIN_CODE_HASH =
      "$2a$10$s6GGBsmS7jmZfQoUoZ/oxeMrsemS82bzK2MEivAK3.js5O1jRMrNu";

  private final JdbcClient jdbcClient;

  public RoomFixtureRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /** 고정 방 행을 넣는다. 이미 있으면 그대로 둔다. */
  public void insert(Instant now) {
    OffsetDateTime created = utc(now.minus(Duration.ofHours(2)));
    OffsetDateTime r3Ended = utc(now.minus(Duration.ofHours(1)));
    insertRoom(StubFixtures.R1_UID, "진격거 2기 정주행", created, null, null);
    insertPrivateRoom(StubFixtures.R2_UID, "예시 작품 비번방", created);
    insertRoom(StubFixtures.R3_UID, "진격거 2기 달리기", created, r3Ended, "EMPTY_TIMEOUT");
    insertParticipation(StubFixtures.R1_UID, StubFixtures.U1, created, null);
    insertParticipation(StubFixtures.R1_UID, StubFixtures.U2, created.plusMinutes(1), null);
    insertParticipation(StubFixtures.R1_UID, StubFixtures.U3, created.plusMinutes(2), null);
    insertParticipation(
        StubFixtures.R1_UID, StubFixtures.U4, created.plusMinutes(3), created.plusMinutes(10));
    insertParticipation(StubFixtures.R2_UID, StubFixtures.U2, created, null);
    insertParticipation(StubFixtures.R3_UID, StubFixtures.U1, created, null);
  }

  /** 고정 방의 참여 행, 방 행 순으로 지운다. */
  public void delete() {
    List<UUID> fixtures = List.of(StubFixtures.R1_UID, StubFixtures.R2_UID, StubFixtures.R3_UID);
    jdbcClient
        .sql(
            "DELETE FROM room_participation WHERE room_id IN (SELECT id FROM room WHERE room_uid IN (:uids))")
        .param("uids", fixtures)
        .update();
    jdbcClient.sql("DELETE FROM room WHERE room_uid IN (:uids)").param("uids", fixtures).update();
  }

  /** 열린 방 전부의 {@code room_uid}. */
  public List<UUID> liveRoomUids() {
    return jdbcClient
        .sql("SELECT room_uid FROM room WHERE status = 'LIVE'")
        .query(UUID.class)
        .list();
  }

  private void insertRoom(
      UUID roomUid,
      String title,
      OffsetDateTime createdAt,
      OffsetDateTime endedAt,
      String endReason) {
    jdbcClient
        .sql(
            """
            INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                              end_cowatch_episode_id, created_by, host_uid, host_version, status,
                              end_reason, created_at, ended_at, updated_at)
            VALUES (:roomUid, :title, 'PUBLIC', :titleId, :start, :end, :host, :host, 0, :status,
                    :endReason, :createdAt, :endedAt, :createdAt)
            ON CONFLICT (room_uid) DO NOTHING
            """)
        .param("roomUid", roomUid)
        .param("title", title)
        .param("titleId", StubFixtures.A1)
        .param("start", StubFixtures.A1_EPISODES.getFirst())
        .param("end", StubFixtures.A1_EPISODES.getLast())
        .param("host", StubFixtures.U1)
        .param("status", endedAt == null ? "LIVE" : "ENDED")
        .param("endReason", endReason)
        .param("createdAt", createdAt)
        .param("endedAt", endedAt)
        .update();
  }

  /** 열린 비번방 — A2 시즌 1 1~3화, 방장 U2. */
  private void insertPrivateRoom(UUID roomUid, String title, OffsetDateTime createdAt) {
    jdbcClient
        .sql(
            """
            INSERT INTO room (room_uid, title, visibility, cowatch_title_id, start_cowatch_episode_id,
                              end_cowatch_episode_id, join_code_hash, created_by, host_uid,
                              host_version, status, created_at, updated_at)
            VALUES (:roomUid, :title, 'PRIVATE', :titleId, :start, :end, :hash, :host, :host, 0,
                    'LIVE', :createdAt, :createdAt)
            ON CONFLICT (room_uid) DO NOTHING
            """)
        .param("roomUid", roomUid)
        .param("title", title)
        .param("titleId", StubFixtures.A2)
        .param("start", StubFixtures.A2_EPISODES.getFirst())
        .param("end", StubFixtures.A2_EPISODES.getLast())
        .param("hash", R2_JOIN_CODE_HASH)
        .param("host", StubFixtures.U2)
        .param("createdAt", createdAt)
        .update();
  }

  private void insertParticipation(
      UUID roomUid, UUID userUid, OffsetDateTime joinedAt, OffsetDateTime kickedAt) {
    jdbcClient
        .sql(
            """
            INSERT INTO room_participation (room_id, user_uid, joined_at, kicked_at, kicked_by)
            SELECT id, :userUid, :joinedAt, :kickedAt, :kickedBy FROM room WHERE room_uid = :roomUid
            ON CONFLICT (room_id, user_uid) DO NOTHING
            """)
        .param("userUid", userUid)
        .param("joinedAt", joinedAt)
        .param("kickedAt", kickedAt)
        .param("kickedBy", kickedAt == null ? null : StubFixtures.U1)
        .param("roomUid", roomUid)
        .update();
  }

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
