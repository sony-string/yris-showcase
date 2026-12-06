package com.yris.admin.cowatch.dto.api.external.response;

import java.util.List;

/**
 * 쿠팡플레이 붙이기·다시 수집 {@code {result, summary, coupangPlayEpisodeTitles}} — TVING {@link
 * TvingCollectResponse} 모양이다(cowatch-extension#66).
 *
 * @param coupangPlayEpisodeTitles 대조용 {@code {videoId, title}} — 이번 요청의 회차만, 저장하지 않는다
 */
public record CoupangPlayCollectResponse(
    CowatchTitleResponse result,
    NetflixCollectResponse.Summary summary,
    List<EpisodeTitle> coupangPlayEpisodeTitles) {

  public record EpisodeTitle(String videoId, String title) {}
}
