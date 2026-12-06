package com.yris.cowatch.common.syncstate;

import java.util.Optional;

/** 방의 기준 동기화 상태 조회 — 동기화 도메인이 구현한다. */
public interface SyncStateProvider {

  /**
   * @param roomId 방
   * @return 아직 없으면 빈 값
   */
  Optional<SyncState> current(String roomId);
}
