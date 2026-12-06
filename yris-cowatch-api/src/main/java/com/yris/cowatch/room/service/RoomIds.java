package com.yris.cowatch.room.service;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 대외 방 ID {@code r_} + 소문자 16진 32자 ↔ {@code room_uid}.
 *
 * <p>형식이 틀린 ID는 RDS를 조회하지 않고 없는 방으로 답한다 — 아무 문자열로 DB를 두드리는 길을 두지 않는다.
 */
public final class RoomIds {

  private static final Pattern ROOM_ID = Pattern.compile("r_[0-9a-f]{32}");

  private RoomIds() {}

  /** {@code room_uid}의 대외 표기. */
  public static String of(UUID roomUid) {
    return "r_" + roomUid.toString().replace("-", "");
  }

  /**
   * 대외 방 ID를 {@code room_uid}로 되돌린다.
   *
   * @return 형식이 틀리면 빈 값
   */
  public static Optional<UUID> parse(String roomId) {
    if (roomId == null || !ROOM_ID.matcher(roomId).matches()) {
      return Optional.empty();
    }
    String hex = roomId.substring(2);
    return Optional.of(
        UUID.fromString(
            hex.substring(0, 8)
                + "-"
                + hex.substring(8, 12)
                + "-"
                + hex.substring(12, 16)
                + "-"
                + hex.substring(16, 20)
                + "-"
                + hex.substring(20)));
  }
}
