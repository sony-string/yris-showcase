package com.yris.core.guide.dto.interdomain.result;

import java.util.Map;

/**
 * 작품 하나의 (시즌, 시즌 안 번호) → 표시 번호 표 — 회차 목록과 같은 조회 SQL이 계산한 값이다(SPEC-FDH-371-api).
 *
 * <p>표기에만 쓴다. 주소·진행도 같은 식별에는 시즌 안 번호를 그대로 쓴다.
 *
 * @param bySeason 시즌 번호 → (시즌 안 번호 → 표시 번호)
 */
public record EpisodeDisplayNumbersResult(Map<Integer, Map<Integer, Integer>> bySeason) {

  public static EpisodeDisplayNumbersResult empty() {
    return new EpisodeDisplayNumbersResult(Map.of());
  }

  /** 표시 번호 — 표에 없는 회차는 시즌 안 번호 그대로다(PRD-FDH-371 NFR-2). */
  public int displayOf(int seasonNumber, int episodeNumber) {
    return bySeason.getOrDefault(seasonNumber, Map.of()).getOrDefault(episodeNumber, episodeNumber);
  }
}
