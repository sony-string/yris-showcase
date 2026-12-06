package com.yris.core.event.dto.interdomain.result;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 쿠루미 이벤트 「오늘의 시장」 — 코스피·코스닥 지수 한 벌.
 *
 * @param indices 지수 목록 — 언제나 코스피·코스닥 순서로 둘 다 있다
 * @param marketStatus 장중인가 마감인가
 * @param asOf 원천이 말하는 기준 시각(두 지수 중 늦은 쪽)
 */
public record KurumiMarketResult(
    List<IndexQuote> indices, MarketStatus marketStatus, Instant asOf) {

  /**
   * 지수 하나.
   *
   * @param code {@code KOSPI} | {@code KOSDAQ}
   * @param value 현재 지수(마감이면 종가)
   * @param change 전일 종가 대비 등락 — 내리면 음수
   * @param changeRate 등락률(퍼센트 숫자, 예: {@code -1.80}은 -1.80%)
   */
  public record IndexQuote(
      String code, BigDecimal value, BigDecimal change, BigDecimal changeRate) {}

  /** 장 상태. */
  public enum MarketStatus {
    OPEN,
    CLOSED
  }
}
