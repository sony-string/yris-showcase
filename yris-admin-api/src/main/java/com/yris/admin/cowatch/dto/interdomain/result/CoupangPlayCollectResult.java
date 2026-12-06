package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * 쿠팡플레이 붙이기·다시 수집 — TVING {@link TvingCollectResult}와 같은 모양이다(cowatch-extension#66).
 *
 * @param summary 넷플릭스와 같은 다섯 칸
 * @param coupangPlayEpisodeTitles 대조용 — 이번 요청의 회차만, 저장하지 않는다(NFR-3)
 */
public record CoupangPlayCollectResult(
    CowatchTitleResult result,
    NetflixCollectResult.Summary summary,
    List<EpisodeTitle> coupangPlayEpisodeTitles) {

  public CoupangPlayCollectResult {
    coupangPlayEpisodeTitles = List.copyOf(coupangPlayEpisodeTitles);
  }

  public record EpisodeTitle(String videoId, String title) {}
}
