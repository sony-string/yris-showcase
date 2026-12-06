package com.yris.cowatch.sync.repository;

import java.util.Optional;

/** 동기화 예약 종류 — 멤버 이름은 방 ID + {@code :} + 종류다. 종류는 침묵 하나다(LD-4). */
public enum SyncTimerKind {
  /** 침묵 마감 — 점수는 받아들인 보고 + 3n, 또는 초기화·교체·침묵 처리 + 다시 잡는 간격. */
  SILENCE("silence");

  private final String tag;

  SyncTimerKind(String tag) {
    this.tag = tag;
  }

  /** {@code sync-op}의 종류 인자이자 지표 태그 값. */
  public String tag() {
    return tag;
  }

  /** 그 방의 이 종류 멤버 이름. */
  public String member(String roomId) {
    return roomId + ":" + tag;
  }

  /**
   * @return 멤버 이름의 방과 종류. 모르는 모양이면 빈 값
   */
  static Optional<DueTimer> parse(String member, String score) {
    int colon = member.lastIndexOf(':');
    if (colon <= 0) {
      return Optional.empty();
    }
    String tag = member.substring(colon + 1);
    for (SyncTimerKind kind : values()) {
      if (kind.tag.equals(tag)) {
        return Optional.of(new DueTimer(member.substring(0, colon), kind, score));
      }
    }
    return Optional.empty();
  }
}
