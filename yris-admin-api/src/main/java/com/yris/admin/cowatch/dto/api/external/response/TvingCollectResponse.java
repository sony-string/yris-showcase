package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/**
 * TVING 붙이기·다시 수집 {@code {result, summary, tvingEpisodeTitles}}(T3·T4) — 넷플릭스 {@link
 * NetflixCollectResponse} 모양이다.
 *
 * @param tvingEpisodeTitles 대조용 {@code {videoId, title}} — 이번 요청의 회차만, 저장하지 않는다
 */
public record TvingCollectResponse(
    CowatchTitleResponse result,
    NetflixCollectResponse.Summary summary,
    List<EpisodeTitle> tvingEpisodeTitles) {

  public record EpisodeTitle(String videoId, String title) {}
}
