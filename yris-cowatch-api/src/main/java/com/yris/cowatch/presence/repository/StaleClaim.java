package com.yris.cowatch.presence.repository;

import java.util.SortedMap;
import java.util.UUID;

/**
 * 복구 원소 판정.
 *
 * @param outcome 결과
 * @param score {@code PROCEED}일 때 읽은 점수
 * @param currentHostId {@code PROCEED}일 때 지금 방장. 방 상태에 없으면 null
 * @param currentHostVersion {@code PROCEED}일 때 지금 방장 버전
 * @param marks {@code PROCEED}일 때 복구 표시 — 유예 버전 → 부재 방장, 버전 오름차순. 그 밖에는 빈 값
 */
public record StaleClaim(
    Outcome outcome,
    String score,
    UUID currentHostId,
    long currentHostVersion,
    SortedMap<Long, UUID> marks) {

  /** 판정 결과. */
  public enum Outcome {
    /** 원소가 없다. */
    GONE,
    /** 아직 마감 전이다. */
    NOT_DUE,
    /** 방 상태가 없다 — 복구 표시와 원소를 지웠다. */
    ROOM_ABSENT,
    /** 복구 표시가 없다 — 원소를 지웠다. */
    STALE,
    /** 위임 처리기를 부른다. */
    PROCEED
  }
}
