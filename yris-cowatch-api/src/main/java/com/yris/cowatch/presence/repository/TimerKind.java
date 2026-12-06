package com.yris.cowatch.presence.repository;

import java.util.Locale;
import java.util.Optional;

/**
 * 타이머 원소 종류 — 원소 이름은 접두 + 방 ID다. 한 방의 유예·빈 방·확인 발행 세 원소를 「원소 셋」이라 부른다. 복구 원소는 원소 셋에 들지 않고 복구 표시가 있는
 * 동안만 있다.
 */
public enum TimerKind {
  /** 방장 유예. */
  GRACE("grace:"),
  /** 빈 방. */
  EMPTY("empty:"),
  /** 시청자 수 확인 발행. */
  VC("vc:"),
  /** 낡은 유예의 복구 — 방장이 바뀐 뒤 지워진 유예의 빠진 기록·방송을 잇는다. */
  STALE("stale:");

  private final String prefix;

  TimerKind(String prefix) {
    this.prefix = prefix;
  }

  /** 그 방의 이 종류 원소 이름. */
  public String member(String roomId) {
    return prefix + roomId;
  }

  /** 지표 태그 값 — 소문자 이름. */
  public String tag() {
    return name().toLowerCase(Locale.ROOT);
  }

  /**
   * @return 원소 이름의 종류와 방 ID. 모르는 모양이면 빈 값
   */
  static Optional<DueTimer> parse(String member, String score) {
    for (TimerKind kind : values()) {
      if (member.startsWith(kind.prefix)) {
        return Optional.of(
            new DueTimer(kind, member.substring(kind.prefix.length()), member, score));
      }
    }
    return Optional.empty();
  }
}
