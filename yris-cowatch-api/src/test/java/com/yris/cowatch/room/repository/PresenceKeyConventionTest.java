package com.yris.cowatch.room.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 접속 상태 스크립트가 읽는 방 키 두 개 — 접속 상태 도메인이 자기 상수로 둔 규약이 방 도메인 키와 같은지 본다. */
class PresenceKeyConventionTest {

  private static final String ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c";

  @Test
  @DisplayName("방 상태 hash 키가 같다")
  void sameRoomInfoKey() {
    assertThat(PresenceRedisKeys.roomInfo(ROOM)).isEqualTo(RoomRedisKeys.info(ROOM));
  }

  @Test
  @DisplayName("입장 순서 zset 키가 같다")
  void sameJoinOrderKey() {
    assertThat(PresenceRedisKeys.joinOrder(ROOM)).isEqualTo(RoomRedisKeys.joinOrder(ROOM));
  }
}
