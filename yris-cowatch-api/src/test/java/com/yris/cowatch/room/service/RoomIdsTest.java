package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 대외 방 ID 표기 ↔ room_uid. */
class RoomIdsTest {

  private static final UUID ROOM_UID = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7c");

  @Test
  @DisplayName("r_ 뒤에 하이픈 없는 소문자 16진 32자로 쓰고, 되읽으면 같은 UUID다")
  void roundTrips() {
    String roomId = RoomIds.of(ROOM_UID);

    assertThat(roomId).isEqualTo("r_0192b3c45d6e7f809a1b2c3d4e5f6a7c");
    assertThat(RoomIds.parse(roomId)).contains(ROOM_UID);
  }

  @ParameterizedTest(name = "[{0}]")
  @NullSource
  @ValueSource(
      strings = {
        "",
        "abc",
        "r_XYZ",
        "r_0192B3C45D6E7F809A1B2C3D4E5F6A7C",
        "r_0192b3c45d6e7f809a1b2c3d4e5f6a7",
        "r_0192b3c45d6e7f809a1b2c3d4e5f6a7cd",
        "r_0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7c",
        "0192b3c45d6e7f809a1b2c3d4e5f6a7c",
        " r_0192b3c45d6e7f809a1b2c3d4e5f6a7c"
      })
  @DisplayName("형식이 틀리면 빈 값이다 — 대문자·길이·하이픈·접두·공백")
  void rejectsMalformed(String roomId) {
    assertThat(RoomIds.parse(roomId)).isEmpty();
  }
}
