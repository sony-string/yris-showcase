package com.yris.cowatch.sync.repository;

import java.util.Map;

/**
 * 읽기 스크립트 결과 — 동기화 상태만 담는다(SD-20).
 *
 * @param code {@code OK}·{@code NO_STATE}
 * @param nowMs 읽은 순간의 Redis 시각
 * @param state 동기화 상태 hash. 없으면 빈 맵
 */
public record SyncReadResult(SyncScriptCode code, long nowMs, Map<String, String> state) {

  public SyncReadResult {
    state = Map.copyOf(state);
  }
}
