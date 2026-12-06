package com.yris.core.event.dto.api.external.response;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 「오늘의 시장」 응답.
 *
 * @param indices 코스피·코스닥 순서의 지수 둘
 * @param marketStatus {@code OPEN} | {@code CLOSED}
 * @param asOf 기준 시각(ISO-8601 UTC)
 */
public record KurumiMarketResponse(List<Index> indices, String marketStatus, Instant asOf) {

  /**
   * 지수 하나.
   *
   * @param code {@code KOSPI} | {@code KOSDAQ}
   * @param value 현재 지수
   * @param change 전일 대비 등락 — 내리면 음수
   * @param changeRate 등락률(퍼센트 숫자)
   */
  public record Index(String code, BigDecimal value, BigDecimal change, BigDecimal changeRate) {}
}
