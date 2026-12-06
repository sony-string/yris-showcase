package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/** Wikidata 짝 — 실패는 오류가 아니라 빈 배열과 {@code FAILED}다(FR-2). */
public record NetflixCandidatesResult(List<Long> netflixTitleIds, String wikidataStatus) {

  public NetflixCandidatesResult {
    netflixTitleIds = List.copyOf(netflixTitleIds);
  }
}
