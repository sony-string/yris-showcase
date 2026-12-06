package com.yris.admin.animemeta.dto.api.external.response;

import java.util.List;

/**
 * 시즌 표시 번호 표 — 서빙 축에 적재된 시즌 전량(ARCH-FDH-371 §5).
 *
 * @param seasons 시즌 번호 오름차순. 적재된 시즌이 없으면 빈 목록이다
 */
public record SeasonDisplayListResponse(List<Season> seasons) {

  /**
   * 시즌 한 줄 — 시작 번호 저장의 응답도 이 모양이다.
   *
   * @param seasonNumber 시즌 번호
   * @param displayStartNumber 시즌 첫 회차의 표시 번호(0 이상)
   * @param episodes 시즌 안 번호 오름차순
   */
  public record Season(int seasonNumber, int displayStartNumber, List<Episode> episodes) {}

  /**
   * 회차 한 줄.
   *
   * @param absoluteNumber 통산 회차 번호
   * @param episodeNumber 시즌 안 번호 — 주소·진행도의 식별 축
   * @param displayEpisodeNumber 사용자에게 적는 번호
   */
  public record Episode(int absoluteNumber, int episodeNumber, int displayEpisodeNumber) {}
}
