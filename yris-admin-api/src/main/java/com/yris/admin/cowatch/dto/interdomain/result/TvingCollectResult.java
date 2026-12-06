package com.yris.admin.cowatch.dto.interdomain.result;

import java.util.List;

/**
 * TVING 붙이기·다시 수집(T3·T4) — 넷플릭스 {@link NetflixCollectResult}와 같은 모양이다(SPEC-FDH-409-admin §3.3).
 *
 * @param summary 넷플릭스와 같은 다섯 칸
 * @param tvingEpisodeTitles 대조용 — 이번 요청의 회차만, 저장하지 않는다(NFR-3)
 */
public record TvingCollectResult(
    CowatchTitleResult result,
    NetflixCollectResult.Summary summary,
    List<EpisodeTitle> tvingEpisodeTitles) {

  public TvingCollectResult {
    tvingEpisodeTitles = List.copyOf(tvingEpisodeTitles);
  }

  public record EpisodeTitle(String videoId, String title) {}
}
