package com.yris.admin.animemeta.dto.interdomain.result;

import java.util.List;

/**
 * 수집분 반영의 <strong>행별</strong> 결과.
 *
 * <p>한 행이 실패해도 나머지는 반영된다 — 행마다 트랜잭션이 따로 닫히기 때문이다. 그래서 응답이 성공·실패 하나로 접히지 않고 행 목록이 된다.
 *
 * @param results 대상이 된 회차마다 한 줄. 반영할 것이 없으면 빈 목록이고 그것도 정상이다
 */
public record EpisodeApplyResult(List<Row> results) {

  /**
   * 반영 결과 한 줄.
   *
   * @param episodeOrdinal 통산 회차 번호
   * @param outcome 반영됨·건너뜀·실패 중 하나
   * @param reason 건너뛰거나 실패한 사유. 반영된 행은 {@code null}이다
   */
  public record Row(int episodeOrdinal, String outcome, String reason) {}
}
