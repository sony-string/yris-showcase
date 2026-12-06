package com.yris.cowatch.sync.repository;

import java.util.Map;

/**
 * 동기화·초기화 스크립트 결과.
 *
 * @param code 결과 코드
 * @param nowMs 스크립트가 쓴 지금(Redis 시각)
 * @param detail {@code DROPPED}의 사유 또는 {@code OK}·{@code EPISODE}·{@code COMPLETED}의 방송 원인. 아니면
 *     null
 * @param state 스크립트가 끝난 뒤의 동기화 상태 hash. 코드가 상태를 싣지 않으면 빈 맵
 */
public record SyncScriptResult(
    SyncScriptCode code, long nowMs, String detail, Map<String, String> state) {

  public SyncScriptResult {
    state = Map.copyOf(state);
  }
}
