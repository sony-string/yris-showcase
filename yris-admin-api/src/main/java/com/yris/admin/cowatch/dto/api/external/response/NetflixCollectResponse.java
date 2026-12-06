package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/** 끼우기·다시 수집 {@code {result, summary, netflixEpisodeTitles}}(§3.5). */
public record NetflixCollectResponse(
    CowatchTitleResponse result, Summary summary, List<NetflixEpisodeTitle> netflixEpisodeTitles) {

  /**
   * @param linked 새로 끼운 수(돌아옴 제외)
   * @param gone 이번에 사라진 회차 통산 번호
   * @param returned 이번에 돌아온 회차 통산 번호
   * @param leftover 남는 회차 수 합
   */
  public record Summary(
      int linked, List<Integer> gone, List<Integer> returned, int leftover, int inUseSkipped) {}
}
