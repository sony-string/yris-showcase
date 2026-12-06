package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * 끼우기·다시 수집의 응답(§3.5).
 *
 * @param netflixEpisodeTitles 대조용 제목 — 저장하지 않는다(LD-3)
 */
public record NetflixCollectResult(
    CowatchTitleResult result, Summary summary, List<EpisodeTitle> netflixEpisodeTitles) {

  public NetflixCollectResult {
    netflixEpisodeTitles = List.copyOf(netflixEpisodeTitles);
  }

  public NetflixCollectResult withResult(CowatchTitleResult replaced) {
    return new NetflixCollectResult(replaced, summary, netflixEpisodeTitles);
  }

  /**
   * @param linked 새로 끼운 수(돌아옴 제외)
   * @param gone 이번에 사라진 회차의 통산 번호
   * @param returned 이번에 돌아온 회차의 통산 번호
   * @param leftover 남는 회차 수 합
   * @param inUseSkipped 다른 같이보기 작품이 써서 건너뛴 수
   */
  public record Summary(
      int linked, List<Integer> gone, List<Integer> returned, int leftover, int inUseSkipped) {

    public Summary {
      gone = List.copyOf(gone);
      returned = List.copyOf(returned);
    }

    public static Summary empty() {
      return new Summary(0, List.of(), List.of(), 0, 0);
    }
  }

  public record EpisodeTitle(long netflixVideoId, String title) {}
}
