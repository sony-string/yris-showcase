package com.yris.admin.animemeta.dto.interdomain.result;

import java.util.List;

/**
 * 시즌 표시 번호 표 — 시즌 번호 오름차순, 회차는 시즌 안 번호 오름차순.
 *
 * @param seasons 적재된 시즌 전량. 없으면 빈 목록이다
 */
public record SeasonDisplayListResult(List<Season> seasons) {

  /**
   * 시즌 한 줄.
   *
   * @param seasonNumber 시즌 번호
   * @param displayStartNumber 시즌 첫 회차의 표시 번호
   * @param episodes 그 시즌 회차 — 가린 회차도 싣는다
   */
  public record Season(int seasonNumber, int displayStartNumber, List<Episode> episodes) {}

  /**
   * 회차 한 줄 — 표시 번호는 조회 SQL이 계산한 값 그대로다.
   *
   * @param absoluteNumber 통산 회차 번호
   * @param episodeNumber 시즌 안 번호
   * @param displayEpisodeNumber 사용자에게 적는 번호
   */
  public record Episode(int absoluteNumber, int episodeNumber, int displayEpisodeNumber) {}
}
