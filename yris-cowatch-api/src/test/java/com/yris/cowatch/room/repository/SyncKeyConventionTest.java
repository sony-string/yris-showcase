package com.yris.cowatch.room.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.sync.repository.SyncRedisKeys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 동기화 스크립트가 읽는 방 상태 hash 키 — 동기화 도메인이 자기 상수로 둔 규약이 방 도메인 키와 같은지 본다. */
class SyncKeyConventionTest {

  private static final String ROOM = "r_0192b3c45d6e7f809a1b2c3d4e5f6a7c";

  @Test
  @DisplayName("방 상태 hash 키가 같다")
  void sameRoomInfoKey() {
    assertThat(SyncRedisKeys.roomInfo(ROOM)).isEqualTo(RoomRedisKeys.info(ROOM));
  }
}
