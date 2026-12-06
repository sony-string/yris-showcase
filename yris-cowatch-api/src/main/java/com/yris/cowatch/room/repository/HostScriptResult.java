package com.yris.cowatch.room.repository;

import java.util.UUID;

/**
 * 방장 교체 스크립트의 결과.
 *
 * @param outcome 판정
 * @param hostId 스크립트가 돌려준 Redis의 지금 방장 — {@code CHANGED}·{@code SAME}일 때만
 * @param hostVersion 스크립트가 돌려준 Redis의 지금 버전 — {@code CHANGED}·{@code SAME}일 때만
 */
public record HostScriptResult(Outcome outcome, UUID hostId, long hostVersion) {

  /** 판정. */
  public enum Outcome {
    ABSENT,
    NOT_MEMBER,
    SAME,
    CHANGED
  }
}
