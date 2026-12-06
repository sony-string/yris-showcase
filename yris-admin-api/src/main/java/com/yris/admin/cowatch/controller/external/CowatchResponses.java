package com.yris.admin.cowatch.controller.external;

import com.yris.admin.cowatch.dto.api.external.response.CoupangPlayCollectResponse;
import com.yris.admin.cowatch.dto.api.external.response.CowatchTitleListItemResponse;
import com.yris.admin.cowatch.dto.api.external.response.CowatchTitleResponse;
import com.yris.admin.cowatch.dto.api.external.response.NetflixCollectResponse;
import com.yris.admin.cowatch.dto.api.external.response.NetflixEpisodeTitle;
import com.yris.admin.cowatch.dto.api.external.response.TvingCollectResponse;
import com.yris.admin.cowatch.dto.interdomain.result.CoupangPlayCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCollectResult;
import com.yris.admin.cowatch.dto.interdomain.result.TvingCollectResult;
import java.util.List;

/** 결과 → 와이어 모양. 칸 이름은 SPEC-FDH-230-api §3이 정본이다(web MSW도 같은 이름을 쓴다). */
final class CowatchResponses {

  private CowatchResponses() {}

  static CowatchTitleResponse title(CowatchTitleResult result) {
    return new CowatchTitleResponse(
        result.cowatchTitleId(),
        result.tmdbId(),
        result.kind(),
        result.titleKo(),
        result.titleEn(),
        result.coverAssetUrl(),
        result.bannerAssetUrl(),
        result.status(),
        result.published(),
        result.upcomingSkipped(),
        result.autoRefresh(),
        result.lastCollectedAt(),
        result.lastCollectedBy(),
        result.lastError() == null
            ? null
            : new CowatchTitleResponse.LastError(
                result.lastError().stage(),
                result.lastError().code(),
                result.lastError().message(),
                result.lastError().at()),
        result.netflixTitles().stream()
            .map(
                netflix ->
                    new CowatchTitleResponse.NetflixTitle(
                        netflix.netflixTitleId(),
                        netflix.foundBy(),
                        netflix.titleMismatch(),
                        netflix.leftoverVideoIds()))
            .toList(),
        result.ottTitles().stream()
            .map(
                ott ->
                    new CowatchTitleResponse.OttTitle(
                        ott.provider(),
                        ott.titleId(),
                        ott.foundBy(),
                        ott.version(),
                        ott.bundleCode(),
                        ott.startCowatchEpisodeId(),
                        ott.titleMismatch(),
                        ott.leftoverVideoIds()))
            .toList(),
        ottStatus(result.ottStatus()),
        result.anime() == null
            ? null
            : new CowatchTitleResponse.Anime(
                result.anime().animeId(), result.anime().registrationTmdbId()),
        result.tmdbEpisodeGroup() == null
            ? null
            : new CowatchTitleResponse.EpisodeGroup(
                result.tmdbEpisodeGroup().groupId(), result.tmdbEpisodeGroup().name()),
        result.episodes().stream()
            .map(
                episode ->
                    new CowatchTitleResponse.Episode(
                        episode.cowatchEpisodeId(),
                        episode.cumulativeNumber(),
                        episode.seasonNumber(),
                        episode.episodeNumber(),
                        episode.numberSource(),
                        episode.autoSeasonNumber(),
                        episode.autoEpisodeNumber(),
                        episode.tmdbSeasonNumber(),
                        episode.tmdbEpisodeNumber(),
                        episode.manuallyAdded(),
                        episode.titleKo(),
                        episode.titleEn(),
                        episode.airDate(),
                        episode.tmdbRuntimeMin(),
                        episode.runtimeSec(),
                        episode.runtimeSource(),
                        episode.netflixVideoId(),
                        episode.netflixTitleId(),
                        episode.linkSource(),
                        episode.goneVideoId(),
                        episode.tmdbMissing(),
                        episode.episodeId(),
                        episode.links().stream()
                            .map(
                                link ->
                                    new CowatchTitleResponse.Link(
                                        link.provider(),
                                        link.videoId(),
                                        link.titleId(),
                                        link.linkSource(),
                                        link.goneVideoId(),
                                        link.runtimeSec()))
                            .toList()))
            .toList());
  }

  /** 작품 × OTT 상태 — 작품 조회와 목록 항목이 같은 모양이다. */
  static List<CowatchTitleResponse.OttStatus> ottStatus(
      List<CowatchTitleResult.OttStatus> statuses) {
    return statuses.stream()
        .map(
            status ->
                new CowatchTitleResponse.OttStatus(
                    status.provider(),
                    status.titleCount(),
                    status.linkCount(),
                    status.missing(),
                    status.lastError() == null
                        ? null
                        : new CowatchTitleResponse.OttError(
                            status.lastError().stage(),
                            status.lastError().code(),
                            status.lastError().message(),
                            status.lastError().at()),
                    status.lastCollectedAt()))
        .toList();
  }

  static CowatchTitleListItemResponse listItem(CowatchTitlePageResult.Item item) {
    return new CowatchTitleListItemResponse(
        item.cowatchTitleId(),
        item.tmdbId(),
        item.kind(),
        item.titleKo(),
        item.titleEn(),
        item.status(),
        item.published(),
        item.episodeCount(),
        item.linkCount(),
        item.runtimeCount(),
        item.animeLink() == null
            ? null
            : new CowatchTitleListItemResponse.AnimeLink(
                item.animeLink().animeId(), item.animeLink().linkedCount()),
        item.lastCollectedAt(),
        item.lastCollectedBy(),
        item.lastError() == null
            ? null
            : new CowatchTitleListItemResponse.LastError(
                item.lastError().stage(), item.lastError().code(), item.lastError().message()),
        item.netflixFoundBy(),
        item.netflixTitleCount(),
        item.autoRefresh(),
        ottStatus(item.ottStatus()));
  }

  static NetflixCollectResponse collect(NetflixCollectResult result) {
    NetflixCollectResult.Summary summary = result.summary();
    return new NetflixCollectResponse(
        title(result.result()),
        new NetflixCollectResponse.Summary(
            summary.linked(),
            summary.gone(),
            summary.returned(),
            summary.leftover(),
            summary.inUseSkipped()),
        episodeTitles(result.netflixEpisodeTitles()));
  }

  static TvingCollectResponse tvingCollect(TvingCollectResult result) {
    NetflixCollectResult.Summary summary = result.summary();
    return new TvingCollectResponse(
        title(result.result()),
        new NetflixCollectResponse.Summary(
            summary.linked(),
            summary.gone(),
            summary.returned(),
            summary.leftover(),
            summary.inUseSkipped()),
        result.tvingEpisodeTitles().stream()
            .map(title -> new TvingCollectResponse.EpisodeTitle(title.videoId(), title.title()))
            .toList());
  }

  static CoupangPlayCollectResponse coupangPlayCollect(CoupangPlayCollectResult result) {
    NetflixCollectResult.Summary summary = result.summary();
    return new CoupangPlayCollectResponse(
        title(result.result()),
        new NetflixCollectResponse.Summary(
            summary.linked(),
            summary.gone(),
            summary.returned(),
            summary.leftover(),
            summary.inUseSkipped()),
        result.coupangPlayEpisodeTitles().stream()
            .map(
                title ->
                    new CoupangPlayCollectResponse.EpisodeTitle(title.videoId(), title.title()))
            .toList());
  }

  private static List<NetflixEpisodeTitle> episodeTitles(
      List<NetflixCollectResult.EpisodeTitle> titles) {
    return titles.stream()
        .map(title -> new NetflixEpisodeTitle(title.netflixVideoId(), title.title()))
        .toList();
  }
}
