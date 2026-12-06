package com.yris.cowatch.guest.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 비회원 표와 비회원 접속 기록 표 — 한 문장씩이라 JPA가 아니라 {@link JdbcClient}로 한다.
 *
 * <p>지우기는 한 번에 {@code limit}행까지다. 90일치를 한 문장으로 지우면 큰 트랜잭션이 표를 오래 붙잡는다.
 */
@Repository
public class GuestRepository {

  private final JdbcClient jdbcClient;

  public GuestRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /** 비회원 행을 만들거나 마지막 이용 시각을 올린다 — 늦게 닿은 쓰기가 시각을 되돌리지 않는다. */
  public void touch(UUID guestId, Instant at) {
    jdbcClient
        .sql(
            """
            INSERT INTO guest (guest_uid, first_seen_at, last_seen_at) VALUES (:guestId, :at, :at)
            ON CONFLICT (guest_uid)
            DO UPDATE SET last_seen_at = GREATEST(guest.last_seen_at, EXCLUDED.last_seen_at)
            """)
        .param("guestId", guestId)
        .param("at", utc(at))
        .update();
  }

  /** 접속 한 번을 남긴다 — 비회원 행이 먼저 있어야 한다({@link #touch}). */
  public void insertAccess(GuestAccessRow access) {
    jdbcClient
        .sql(
            """
            INSERT INTO guest_access (guest_uid, kind, room_id, client_ip, user_agent, accessed_at)
            VALUES (:guestId, :kind, :roomId, :clientIp, :userAgent, :at)
            """)
        .param("guestId", access.guestId())
        .param("kind", access.kind())
        .param("roomId", access.roomId())
        .param("clientIp", access.clientIp())
        .param("userAgent", access.userAgent())
        .param("at", utc(access.at()))
        .update();
  }

  /**
   * 기준 시각보다 앞선 접속 기록을 오래된 것부터 {@code limit}행까지 지운다. 순서를 주는 것은 접속 시각 색인으로 찾게 하려는 것이다 — 순서가 없으면 플래너가
   * 표를 앞에서부터 훑어 {@code limit}행을 모으는 쪽을 고를 수 있고, 앞쪽 행이 지워진 뒤 회차부터는 표 대부분을 읽는다.
   *
   * @return 지운 행 수 — {@code limit}과 같으면 더 남았을 수 있다
   */
  public int deleteAccessBefore(Instant cutoff, int limit) {
    return jdbcClient
        .sql(
            """
            DELETE FROM guest_access
             WHERE id IN (SELECT id FROM guest_access WHERE accessed_at < :cutoff
                           ORDER BY accessed_at LIMIT :limit)
            """)
        .param("cutoff", utc(cutoff))
        .param("limit", limit)
        .update();
  }

  /**
   * 마지막 이용이 기준 시각보다 앞선 비회원 번호 — {@code limit}명까지, 그 행들을 잠근다. 트랜잭션 안에서 부른다.
   *
   * <p>잠근 동안 같은 비회원의 재방문(마지막 이용 올리기)은 이 트랜잭션이 끝날 때까지 기다린다 — 정리 도중에 돌아온 비회원의 행을 지우지 않게. 다른 대가 이미 잠근
   * 행은 건너뛴다.
   */
  public List<UUID> lockInactive(Instant cutoff, int limit) {
    return jdbcClient
        .sql(
            """
            SELECT guest_uid FROM guest WHERE last_seen_at < :cutoff
             ORDER BY last_seen_at LIMIT :limit FOR UPDATE SKIP LOCKED
            """)
        .param("cutoff", utc(cutoff))
        .param("limit", limit)
        .query(UUID.class)
        .list();
  }

  /**
   * 그 번호들 중 지금도 마지막 이용이 기준 시각보다 앞선 비회원 행만 지운다 — 고르는 사이에 다시 온 비회원은 남는다.
   *
   * @return 지운 행 수
   */
  public int deleteInactive(Collection<UUID> guestIds, Instant cutoff) {
    if (guestIds.isEmpty()) {
      return 0;
    }
    return jdbcClient
        .sql("DELETE FROM guest WHERE guest_uid IN (:guestIds) AND last_seen_at < :cutoff")
        .param("guestIds", guestIds)
        .param("cutoff", utc(cutoff))
        .update();
  }

  /** 시각은 오프셋을 붙여 보낸다 — 드라이버가 JVM 기본 시간대로 해석할 여지를 없앤다. */
  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
