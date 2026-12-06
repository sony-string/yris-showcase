package com.yris.core.progress;

/**
 * 읽음 이력의 두 축 (SD-1).
 *
 * <p>축을 값으로 다루는 곳은 <b>동기화 병합뿐</b>이다 — 병합은 두 축을 한 트랜잭션에서 처리하며 어느 축의 항목이 제외됐는지 응답에 실어야 한다(§5 {@code
 * skipped[].axis}). 저장·조회 경로는 축마다 코드가 갈려 있어(엔티티·저장소·서비스 분리) 이 enum이 필요 없다.
 *
 * <p>코드 안에서는 enum, API 경계에서는 문자열이다(backend/conventions.md enum 표현) — 와이어 값은 응답 필드명과 같은
 * lowerCamel이다.
 */
public enum ReadingHistoryAxis {
  PROGRESS("progress"),
  RECENT_VIEW("recentView");

  private final String code;

  ReadingHistoryAxis(String code) {
    this.code = code;
  }

  /** API 경계 표기. */
  public String code() {
    return code;
  }
}
