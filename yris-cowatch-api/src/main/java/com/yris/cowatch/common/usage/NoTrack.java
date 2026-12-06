package com.yris.cowatch.common.usage;

/**
 * 기록 거부 신호 — 브라우저 표준 {@code Sec-GPC}와 웹·확장이 싣는 {@code X-Yris-No-Track}. 둘 중 하나라도 {@code 1}이면 사건을
 * 방문자 번호 없이 남긴다.
 */
public final class NoTrack {

  /** 웹·확장이 싣는 거부 표시 헤더(요청 헤더·STOMP CONNECT 네이티브 헤더). */
  public static final String HEADER = "X-Yris-No-Track";

  /** 브라우저가 붙이는 Global Privacy Control 헤더 — 핸드셰이크·REST 요청에서만 읽는다. */
  public static final String GPC_HEADER = "Sec-GPC";

  private NoTrack() {}

  /**
   * @param value 헤더 값
   * @return 앞뒤 공백을 뺀 값이 정확히 {@code 1}이면 true — {@code 0}·{@code true}·빈 값·없음은 거부가 아니다
   */
  public static boolean signals(String value) {
    return value != null && value.strip().equals("1");
  }

  /**
   * @param gpc {@code Sec-GPC} 값
   * @param noTrack {@code X-Yris-No-Track} 값
   * @return 둘 중 하나라도 거부 신호인지
   */
  public static boolean optedOut(String gpc, String noTrack) {
    return signals(gpc) || signals(noTrack);
  }
}
