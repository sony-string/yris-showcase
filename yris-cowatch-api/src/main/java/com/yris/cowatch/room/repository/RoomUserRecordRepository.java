package com.yris.cowatch.room.repository;

import java.util.Collection;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 사용자 번호가 실린 방 기록 중 비회원 정리가 지우는 것 — 참여 행이다. 그 사용자의 것이라 지운다.
 *
 * <p>방 기록의 다른 사용자 칸(방장·방을 만든 사람·강퇴한 사람·위임 기록의 두 방장)은 손대지 않는다 — 비회원은 방을 만들지도, 방장이 되지도, 내보내지도 못해 그
 * 칸들에 비회원 번호가 들어갈 일이 없다.
 */
@Repository
public class RoomUserRecordRepository {

  private final JdbcClient jdbcClient;

  public RoomUserRecordRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  public int deleteParticipations(Collection<UUID> userIds) {
    return jdbcClient
        .sql("DELETE FROM room_participation WHERE user_uid IN (:userIds)")
        .param("userIds", userIds)
        .update();
  }
}
