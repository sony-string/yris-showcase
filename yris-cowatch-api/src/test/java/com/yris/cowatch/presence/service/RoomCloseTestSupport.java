package com.yris.cowatch.presence.service;

import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.List;

/** 빈 방·회차 완료 종료 단위 테스트 공통 — 방 스냅샷과 지표 읽기. */
final class RoomCloseTestSupport {

  static final String ROOM = "r_0192a0000000700080000000000000aa";

  private RoomCloseTestSupport() {}

  /** 회차 범위가 A1 4127~4138인 방. */
  static RoomSnapshot room(String roomId, RoomStatus status) {
    return new RoomSnapshot(
        roomId,
        "방",
        status,
        null,
        null,
        new EpisodeRange(new EpisodeRef(4127, 2, 1), new EpisodeRef(4138, 2, 12)),
        null,
        0,
        0,
        null,
        Instant.parse("2026-09-30T03:00:00Z"),
        status == RoomStatus.ENDED ? Instant.parse("2026-09-30T03:30:00Z") : null,
        null,
        null,
        List.of(),
        null,
        null);
  }

  static double counter(MeterRegistry meters, String name, String... tags) {
    Counter counter = meters.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }
}
