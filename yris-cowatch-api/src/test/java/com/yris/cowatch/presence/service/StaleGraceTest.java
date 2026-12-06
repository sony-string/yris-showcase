package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 복구 표시에서 유예마다 바로 다음 버전의 방장을 찾는다 — 한 칸 위 표시의 부재 방장이거나 지금 방장, 둘 다 아니면 모른다. */
class StaleGraceTest {

  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID U3 = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final UUID U4 = UUID.fromString("00000000-0000-7000-8000-000000000004");

  private static StaleGrace resolve(UUID current, long version, Map<Long, UUID> marks) {
    return StaleGrace.resolve(ROOM, current, version, new TreeMap<>(marks));
  }

  @Test
  @DisplayName("표시 하나에 지금 버전이 한 칸 위면 다음 방장은 지금 방장이다")
  void currentHostFollowsOneStep() {
    assertThat(resolve(U2, 1, Map.of(0L, U1)).marks())
        .containsExactly(new StaleGrace.Mark(0, U1, U2));
  }

  @Test
  @DisplayName("표시가 이어진 칸이면 앞 칸의 다음 방장은 뒤 칸의 부재 방장이고, 마지막 칸만 지금 방장이다")
  void chainsConsecutiveMarks() {
    assertThat(resolve(U3, 2, Map.of(1L, U2, 0L, U1)).marks())
        .containsExactly(new StaleGrace.Mark(0, U1, U2), new StaleGrace.Mark(1, U2, U3));
  }

  @Test
  @DisplayName("사이에 표시 없는 칸이 있으면 그 앞 칸의 다음 방장은 모른다")
  void leavesGapUnknown() {
    assertThat(resolve(U4, 3, Map.of(0L, U1, 2L, U3)).marks())
        .containsExactly(new StaleGrace.Mark(0, U1, null), new StaleGrace.Mark(2, U3, U4));
  }

  @Test
  @DisplayName("지금 버전이 두 칸 이상 위고 이어지는 표시도 없으면 다음 방장은 모른다")
  void unknownWhenVersionJumped() {
    assertThat(resolve(U3, 2, Map.of(0L, U1)).marks())
        .containsExactly(new StaleGrace.Mark(0, U1, null));
  }

  @Test
  @DisplayName("방 상태가 없어 지금 방장을 모르면 마지막 칸의 다음 방장도 모른다")
  void unknownWithoutCurrentHost() {
    StaleGrace stale = resolve(null, 0, Map.of(0L, U1));

    assertThat(stale.currentHostId()).isNull();
    assertThat(stale.marks()).containsExactly(new StaleGrace.Mark(0, U1, null));
  }
}
