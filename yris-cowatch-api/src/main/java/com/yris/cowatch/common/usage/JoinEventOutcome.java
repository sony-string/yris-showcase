package com.yris.cowatch.common.usage;

import java.util.Locale;

/** 방 입장 사건의 결과 — 사건 줄 {@code outcome} 칸의 닫힌 값 목록. 집계의 「입장」은 {@link #NEW}·{@link #EXISTING}이다. */
public enum JoinEventOutcome {
  NEW,
  EXISTING,
  CODE_REQUIRED,
  WRONG_CODE,
  CODE_FORMAT_INVALID,
  ATTEMPTS_EXCEEDED,
  KICKED,
  ROOM_NOT_FOUND,
  ROOM_ENDED,
  ERROR;

  /**
   * @return 사건 줄에 싣는 값(소문자 스네이크)
   */
  public String wireValue() {
    return name().toLowerCase(Locale.ROOT);
  }
}
