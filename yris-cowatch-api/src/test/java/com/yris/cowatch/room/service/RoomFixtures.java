package com.yris.cowatch.room.service;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.room.repository.RoomRow;
import com.yris.cowatch.room.repository.RoomState;
import java.time.Instant;
import java.util.UUID;

/** 방 서비스 단위 테스트가 함께 쓰는 방 상태·방 행. */
final class RoomFixtures {

  static final UUID ROOM_UID = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7c");
  static final String ROOM = RoomIds.of(ROOM_UID);
  static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-000000000002");
  static final UUID OTHER = UUID.fromString("00000000-0000-7000-8000-000000000003");
  static final Instant CREATED_AT = Instant.parse("2026-09-30T00:00:00Z");

  private RoomFixtures() {}

  static RoomState openState(UUID hostId, long hostVersion) {
    return new RoomState(
        ROOM,
        RoomStatus.LIVE,
        RoomVisibility.PUBLIC,
        "3기 정주행",
        17,
        4127,
        4138,
        hostId,
        hostVersion,
        CREATED_AT.toEpochMilli(),
        1);
  }

  static RoomRow liveRow(UUID hostId, long hostVersion) {
    return row(hostId, hostVersion, RoomStatus.LIVE, null, null);
  }

  static RoomRow endedRow(String reason) {
    return row(HOST, 0, RoomStatus.ENDED, reason, CREATED_AT.plusSeconds(3600));
  }

  private static RoomRow row(
      UUID hostId, long hostVersion, RoomStatus status, String endReason, Instant endedAt) {
    return new RoomRow(
        1L,
        ROOM_UID,
        "3기 정주행",
        RoomVisibility.PUBLIC,
        17,
        4127,
        4138,
        hostId,
        hostVersion,
        status,
        endReason,
        CREATED_AT,
        endedAt,
        false,
        OttProvider.NETFLIX);
  }
}
