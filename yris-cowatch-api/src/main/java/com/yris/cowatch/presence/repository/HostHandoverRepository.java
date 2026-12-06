package com.yris.cowatch.presence.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 방장 위임 기록 테이블 — 한 문장 upsert라 JPA가 아니라 {@link JdbcClient}로 한다. */
@Repository
public class HostHandoverRepository {

  private final JdbcClient jdbcClient;

  public HostHandoverRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /**
   * 위임 한 번을 적는다. 같은 방·방장 버전이 이미 있으면 첫 행을 그대로 두되 한 행을 건드린다.
   *
   * @return 건드린 행 수 — 0이면 방 행이 없다
   */
  public int insert(
      UUID roomUid,
      UUID previousHostUid,
      UUID newHostUid,
      long hostVersion,
      String reason,
      Instant handedOverAt) {
    return jdbcClient
        .sql(
            """
            INSERT INTO room_host_handover
                (room_id, previous_host_uid, new_host_uid, host_version, reason, handed_over_at)
            SELECT id, :prev, :new, :ver, :reason, :at FROM room WHERE room_uid = :roomUid
            ON CONFLICT (room_id, host_version)
            DO UPDATE SET host_version = room_host_handover.host_version
            """)
        .param("prev", previousHostUid)
        .param("new", newHostUid)
        .param("ver", hostVersion)
        .param("reason", reason)
        .param("at", OffsetDateTime.ofInstant(handedOverAt, ZoneOffset.UTC))
        .param("roomUid", roomUid)
        .update();
  }
}
