package com.yris.admin.cowatch.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.cowatch.dto.api.external.request.CoupangPlayLinkRequest;
import com.yris.admin.cowatch.dto.api.external.request.CoupangPlayRefreshFailureRequest;
import com.yris.admin.cowatch.dto.api.external.request.CoupangPlayRefreshRequest;
import com.yris.admin.cowatch.dto.api.external.request.CoupangPlayTitlesRequest;
import com.yris.admin.cowatch.dto.api.external.request.EpisodeGroupRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixAttachRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixLinkRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixPreviewRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixRefreshFailureRequest;
import com.yris.admin.cowatch.dto.api.external.request.NetflixRefreshRequest;
import com.yris.admin.cowatch.dto.api.external.request.TvingLinkRequest;
import com.yris.admin.cowatch.dto.api.external.request.TvingRefreshFailureRequest;
import com.yris.admin.cowatch.dto.api.external.request.TvingRefreshRequest;
import com.yris.admin.cowatch.dto.api.external.request.TvingTitlesRequest;
import com.yris.admin.cowatch.dto.api.external.response.CoupangPlayCollectResponse;
import com.yris.admin.cowatch.dto.api.external.response.CoupangPlayPreviewResponse;
import com.yris.admin.cowatch.dto.api.external.response.CowatchTitleWriteResponse;
import com.yris.admin.cowatch.dto.api.external.response.NetflixCandidatesResponse;
import com.yris.admin.cowatch.dto.api.external.response.NetflixCollectResponse;
import com.yris.admin.cowatch.dto.api.external.response.NetflixConfigResponse;
import com.yris.admin.cowatch.dto.api.external.response.NetflixPreviewResponse;
import com.yris.admin.cowatch.dto.api.external.response.TmdbBackdropsResponse;
import com.yris.admin.cowatch.dto.api.external.response.TmdbCandidatesResponse;
import com.yris.admin.cowatch.dto.api.external.response.TmdbEpisodeGroupsResponse;
import com.yris.admin.cowatch.dto.api.external.response.TmdbPreviewResponse;
import com.yris.admin.cowatch.dto.api.external.response.TmdbRefreshResponse;
import com.yris.admin.cowatch.dto.api.external.response.TvingCollectResponse;
import com.yris.admin.cowatch.dto.api.external.response.TvingConfigResponse;
import com.yris.admin.cowatch.dto.api.external.response.TvingPreviewResponse;
import com.yris.admin.cowatch.dto.interdomain.command.AttachCoupangPlayTitlesCommand;
import com.yris.admin.cowatch.dto.interdomain.command.AttachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.AttachTvingTitlesCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshCoupangPlayCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshNetflixCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTmdbCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTvingCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportCoupangPlayRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportNetflixRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ReportTvingRefreshFailureCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SelectEpisodeGroupCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetCoupangPlayLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetNetflixLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SetTvingLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CoupangPlayPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.query.NetflixPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.query.TmdbCandidateQuery;
import com.yris.admin.cowatch.dto.interdomain.query.TmdbPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.query.TvingPreviewQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CoupangPlayPreviewResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixCandidatesResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixConfigResult;
import com.yris.admin.cowatch.dto.interdomain.result.NetflixPreviewResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbBackdropsResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbCandidatesResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbEpisodeGroupsResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbPreviewResult;
import com.yris.admin.cowatch.dto.interdomain.result.TmdbRefreshResult;
import com.yris.admin.cowatch.dto.interdomain.result.TvingConfigResult;
import com.yris.admin.cowatch.dto.interdomain.result.TvingPreviewResult;
import com.yris.admin.cowatch.service.CowatchCollectService;
import com.yris.admin.cowatch.service.CowatchCoupangPlayService;
import com.yris.admin.cowatch.service.CowatchTvingService;
import jakarta.validation.constraints.Positive;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 같이보기 수집 표면 — TMDB 후보·미리보기·다시 받기·배경 목록·에피소드 그룹 후보·정하기, 넷플릭스 짝·미리 모으기·끼우기·다시 수집·실패 보고·직접 넣기·쿼리
 * 설정(ARCH §5.1).
 *
 * <p>서버는 넷플릭스를 부르지 않는다(SD-28). 넷플릭스 올리기 — {@code netflix-previews}·{@code
 * netflix-titles}(POST)·{@code netflix-refresh}·{@code netflix-refresh-failures}·{@code
 * netflix-link}(PUT) — 는 어드민 확장이 모은 결과를 화면이 관리자 세션으로 보내는 것이고, JSON 본문만 받는다. 다른 형식은 415다 — CSRF 토큰이
 * 없으므로 브라우저 프리플라이트를 강제하는 것이 같은 사이트 형제 출처의 단순 요청을 막는 장치다(§3.1).
 */
@RestController
@RequestMapping("/v1/cowatch-titles")
public class CowatchCollectController {

  private final CowatchCollectService cowatchCollectService;
  private final CowatchTvingService cowatchTvingService;
  private final CowatchCoupangPlayService cowatchCoupangPlayService;

  public CowatchCollectController(
      CowatchCollectService cowatchCollectService,
      CowatchTvingService cowatchTvingService,
      CowatchCoupangPlayService cowatchCoupangPlayService) {
    this.cowatchCollectService = cowatchCollectService;
    this.cowatchTvingService = cowatchTvingService;
    this.cowatchCoupangPlayService = cowatchCoupangPlayService;
  }

  /** #3 TMDB 후보 검색. */
  @GetMapping("/tmdb-candidates")
  public TmdbCandidatesResponse tmdbCandidates(
      @RequestParam(name = "query", required = false) String query) {
    TmdbCandidatesResult result =
        cowatchCollectService.tmdbCandidates(new TmdbCandidateQuery(query));
    return new TmdbCandidatesResponse(
        result.items().stream()
            .map(
                item ->
                    new TmdbCandidatesResponse.Item(
                        item.tmdbId(),
                        item.kind(),
                        item.title(),
                        item.originalTitle(),
                        item.firstAirDate(),
                        item.netflixTitleIds(),
                        item.savedCowatchTitleId()))
            .toList(),
        result.wikidataStatus());
  }

  /** #4 저장 전 회차 표 — {@code kind}가 없으면 TV. */
  @GetMapping("/tmdb-preview")
  public TmdbPreviewResponse tmdbPreview(
      @RequestParam(name = "tmdbId", required = false) String tmdbId,
      @RequestParam(name = "kind", required = false) String kind) {
    TmdbPreviewResult result =
        cowatchCollectService.tmdbPreview(new TmdbPreviewQuery(tmdbId, kind));
    return new TmdbPreviewResponse(
        result.episodes().stream()
            .map(
                episode ->
                    new TmdbPreviewResponse.Episode(
                        episode.cumulativeNumber(),
                        episode.seasonNumber(),
                        episode.episodeNumber(),
                        episode.titleKo(),
                        episode.titleEn(),
                        episode.airDate(),
                        episode.tmdbRuntimeMin(),
                        episode.runtimeSec()))
            .toList(),
        result.upcomingSkipped(),
        result.specialsSkipped());
  }

  /** #6 TMDB 다시 받기. */
  @PostMapping("/{cowatchTitleId}/tmdb-refresh")
  public TmdbRefreshResponse tmdbRefresh(
      @PathVariable @Positive long cowatchTitleId, @AuthenticatedAdmin String actorName) {
    return refreshResponse(
        cowatchCollectService.tmdbRefresh(new RefreshTmdbCommand(cowatchTitleId, actorName)));
  }

  private static TmdbRefreshResponse refreshResponse(TmdbRefreshResult result) {
    return new TmdbRefreshResponse(
        CowatchResponses.title(result.result()),
        new TmdbRefreshResponse.Summary(
            result.summary().added(), result.summary().tmdbMissing(), result.summary().returned()));
  }

  /** #27 TMDB 배경 목록 — 언어 없는 배경, 대표 배경이 첫 자리. 쓰지 않는다. */
  @GetMapping("/{cowatchTitleId}/tmdb-backdrops")
  public TmdbBackdropsResponse tmdbBackdrops(@PathVariable @Positive long cowatchTitleId) {
    TmdbBackdropsResult result = cowatchCollectService.tmdbBackdrops(cowatchTitleId);
    return new TmdbBackdropsResponse(
        result.backdrops().stream()
            .map(
                backdrop ->
                    new TmdbBackdropsResponse.Backdrop(
                        backdrop.filePath(),
                        backdrop.width(),
                        backdrop.height(),
                        backdrop.imageUrl(),
                        backdrop.thumbnailUrl()))
            .toList());
  }

  /** #28 TMDB 에피소드 그룹 후보 — 쓰지 않는다. 영화는 409. */
  @GetMapping("/{cowatchTitleId}/tmdb-episode-groups")
  public TmdbEpisodeGroupsResponse tmdbEpisodeGroups(@PathVariable @Positive long cowatchTitleId) {
    TmdbEpisodeGroupsResult result = cowatchCollectService.tmdbEpisodeGroups(cowatchTitleId);
    return new TmdbEpisodeGroupsResponse(
        result.selectedGroupId(),
        result.groups().stream()
            .map(
                group ->
                    new TmdbEpisodeGroupsResponse.Group(
                        group.groupId(),
                        group.name(),
                        group.type(),
                        group.usable(),
                        group.unusableReason(),
                        group.seasons().stream()
                            .map(
                                season ->
                                    new TmdbEpisodeGroupsResponse.Season(
                                        season.seasonNumber(), season.episodeCount()))
                            .toList(),
                        group.ungroupedCount()))
            .toList());
  }

  /** #29 그룹 정하기·풀기 — 다시 받기와 같은 병합으로 바로 저장한다. 응답은 #6과 같은 모양이다. */
  @PutMapping("/{cowatchTitleId}/tmdb-episode-group")
  public TmdbRefreshResponse selectEpisodeGroup(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody EpisodeGroupRequest request,
      @AuthenticatedAdmin String actorName) {
    return refreshResponse(
        cowatchCollectService.selectEpisodeGroup(
            new SelectEpisodeGroupCommand(cowatchTitleId, request.groupId(), actorName)));
  }

  /** #24 넷플릭스 {@code Videos} 쿼리 설정 — 리터럴 경로라 {@code /{cowatchTitleId}}보다 먼저 맞는다. */
  @GetMapping("/netflix-config")
  public NetflixConfigResponse netflixConfig() {
    NetflixConfigResult result = cowatchCollectService.netflixConfig();
    return new NetflixConfigResponse(result.videosQueryId(), result.videosQueryVersion());
  }

  /** #8 Wikidata 짝. */
  @GetMapping("/{cowatchTitleId}/netflix-candidates")
  public NetflixCandidatesResponse netflixCandidates(@PathVariable @Positive long cowatchTitleId) {
    NetflixCandidatesResult result = cowatchCollectService.netflixCandidates(cowatchTitleId);
    return new NetflixCandidatesResponse(result.netflixTitleIds(), result.wikidataStatus());
  }

  /** #9 미리 모으기 — 쓰지 않는다. */
  @PostMapping(
      path = "/{cowatchTitleId}/netflix-previews",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public NetflixPreviewResponse netflixPreview(
      @PathVariable @Positive long cowatchTitleId, @RequestBody NetflixPreviewRequest request) {
    NetflixPreviewResult result =
        cowatchCollectService.netflixPreview(
            new NetflixPreviewQuery(
                cowatchTitleId, request.collected(), request.extensionVersion()));
    return new NetflixPreviewResponse(
        result.netflixTitleId(),
        result.netflixTitle(),
        result.titleMismatch(),
        result.episodes().stream()
            .map(
                episode ->
                    new NetflixPreviewResponse.Episode(
                        episode.netflixVideoId(),
                        episode.seasonName(),
                        episode.number(),
                        episode.title()))
            .toList(),
        result.emptyEpisodeCount(),
        result.leftoverCount(),
        result.inUseSkipped());
  }

  /** #10 붙이고 끼우기 — 미리 모은 결과를 그대로 올린다. */
  @PostMapping(
      path = "/{cowatchTitleId}/netflix-titles",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public NetflixCollectResponse attach(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody NetflixAttachRequest request,
      @AuthenticatedAdmin String actorName) {
    return CowatchResponses.collect(
        cowatchCollectService.attach(
            new AttachNetflixTitleCommand(
                cowatchTitleId,
                request.collected(),
                request.foundBy(),
                request.extensionVersion(),
                actorName)));
  }

  /** #11 넷플릭스 다시 수집. */
  @PostMapping(
      path = "/{cowatchTitleId}/netflix-refresh",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public NetflixCollectResponse netflixRefresh(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody NetflixRefreshRequest request,
      @AuthenticatedAdmin String actorName) {
    return CowatchResponses.collect(
        cowatchCollectService.netflixRefresh(
            new RefreshNetflixCommand(
                cowatchTitleId,
                request.collected(),
                request.manualChecks(),
                request.extensionVersion(),
                actorName)));
  }

  /** #23 다시 수집 실패 보고 — 확장 수집이 실패하면 화면이 알린다. */
  @PostMapping(
      path = "/{cowatchTitleId}/netflix-refresh-failures",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchTitleWriteResponse reportNetflixRefreshFailure(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody NetflixRefreshFailureRequest request,
      @AuthenticatedAdmin String actorName) {
    return new CowatchTitleWriteResponse(
        CowatchResponses.title(
            cowatchCollectService.reportRefreshFailure(
                new ReportNetflixRefreshFailureCommand(
                    cowatchTitleId,
                    request.code(),
                    request.reason(),
                    request.netflixTitleId(),
                    request.extensionVersion(),
                    actorName))));
  }

  /** #14 링크 직접 넣기. */
  @PutMapping(
      path = "/{cowatchTitleId}/episodes/{cowatchEpisodeId}/netflix-link",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchTitleWriteResponse setNetflixLink(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @RequestBody NetflixLinkRequest request,
      @AuthenticatedAdmin String actorName) {
    return new CowatchTitleWriteResponse(
        CowatchResponses.title(
            cowatchCollectService.setNetflixLink(
                new SetNetflixLinkCommand(
                    cowatchTitleId,
                    cowatchEpisodeId,
                    request.netflixVideoId(),
                    request.ownerNetflixTitleId(),
                    request.extensionVersion(),
                    actorName))));
  }

  // ─────────────────────────── TVING (SPEC-FDH-409-admin §3.1) ───────────────────────────

  /** T1 TVING 웹 공개 설정 — 리터럴 경로라 {@code /{cowatchTitleId}}보다 먼저 맞는다. */
  @GetMapping("/tving-config")
  public TvingConfigResponse tvingConfig() {
    TvingConfigResult result = cowatchTvingService.config();
    return new TvingConfigResponse(result.apiKey(), result.fixedParams());
  }

  /** T2 TVING 미리보기 — 쓰지 않는다. */
  @PostMapping(
      path = "/{cowatchTitleId}/tving-previews",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public TvingPreviewResponse tvingPreview(
      @PathVariable @Positive long cowatchTitleId, @RequestBody TvingTitlesRequest request) {
    TvingPreviewResult result =
        cowatchTvingService.preview(
            new TvingPreviewQuery(cowatchTitleId, request.titles(), request.extensionVersion()));
    return new TvingPreviewResponse(
        result.titles().stream()
            .map(
                title ->
                    new TvingPreviewResponse.Title(
                        title.tvingTitleId(),
                        title.title(),
                        title.titleMismatch(),
                        title.startCowatchEpisodeId(),
                        title.pairs().stream()
                            .map(
                                pair ->
                                    new TvingPreviewResponse.Pair(
                                        pair.cowatchEpisodeId(), pair.videoId()))
                            .toList(),
                        title.leftoverCount(),
                        title.inUseSkipped()))
            .toList(),
        result.emptyEpisodeCount());
  }

  /** T3 TVING 붙이기 — 미리보기의 모은 결과를 그대로 올린다. */
  @PostMapping(path = "/{cowatchTitleId}/tving-titles", consumes = MediaType.APPLICATION_JSON_VALUE)
  public TvingCollectResponse tvingAttach(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody TvingTitlesRequest request,
      @AuthenticatedAdmin String actorName) {
    return CowatchResponses.tvingCollect(
        cowatchTvingService.attach(
            new AttachTvingTitlesCommand(
                cowatchTitleId, request.titles(), request.extensionVersion(), actorName)));
  }

  /** T4 TVING 다시 수집. */
  @PostMapping(
      path = "/{cowatchTitleId}/tving-refresh",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public TvingCollectResponse tvingRefresh(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody TvingRefreshRequest request,
      @AuthenticatedAdmin String actorName) {
    return CowatchResponses.tvingCollect(
        cowatchTvingService.refresh(
            new RefreshTvingCommand(
                cowatchTitleId, request.collected(), request.extensionVersion(), actorName)));
  }

  /** T5 TVING 다시 수집 실패 보고. */
  @PostMapping(
      path = "/{cowatchTitleId}/tving-refresh-failures",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchTitleWriteResponse reportTvingRefreshFailure(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody TvingRefreshFailureRequest request,
      @AuthenticatedAdmin String actorName) {
    return new CowatchTitleWriteResponse(
        CowatchResponses.title(
            cowatchTvingService.reportRefreshFailure(
                new ReportTvingRefreshFailureCommand(
                    cowatchTitleId,
                    request.code(),
                    request.reason(),
                    request.tvingTitleId(),
                    request.extensionVersion(),
                    actorName))));
  }

  /** T6 TVING 링크 직접 넣기. */
  @PutMapping(
      path = "/{cowatchTitleId}/episodes/{cowatchEpisodeId}/tving-link",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchTitleWriteResponse setTvingLink(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @RequestBody TvingLinkRequest request,
      @AuthenticatedAdmin String actorName) {
    return new CowatchTitleWriteResponse(
        CowatchResponses.title(
            cowatchTvingService.setLink(
                new SetTvingLinkCommand(
                    cowatchTitleId,
                    cowatchEpisodeId,
                    request.videoId(),
                    request.ownerTvingTitleId(),
                    request.runtimeSec(),
                    request.openingSec(),
                    request.recapSec(),
                    request.version(),
                    request.extensionVersion(),
                    actorName))));
  }

  // ───────────────── 쿠팡플레이 (cowatch-extension#66, TVING 갈래 본뜸) ─────────────────

  /** 쿠팡플레이 미리보기 — 쓰지 않는다. */
  @PostMapping(
      path = "/{cowatchTitleId}/coupang-play-previews",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CoupangPlayPreviewResponse coupangPlayPreview(
      @PathVariable @Positive long cowatchTitleId, @RequestBody CoupangPlayTitlesRequest request) {
    CoupangPlayPreviewResult result =
        cowatchCoupangPlayService.preview(
            new CoupangPlayPreviewQuery(
                cowatchTitleId, request.titles(), request.extensionVersion()));
    return new CoupangPlayPreviewResponse(
        result.titles().stream()
            .map(
                title ->
                    new CoupangPlayPreviewResponse.Title(
                        title.coupangPlayTitleId(),
                        title.title(),
                        title.titleMismatch(),
                        title.startCowatchEpisodeId(),
                        title.pairs().stream()
                            .map(
                                pair ->
                                    new CoupangPlayPreviewResponse.Pair(
                                        pair.cowatchEpisodeId(), pair.videoId()))
                            .toList(),
                        title.leftoverCount(),
                        title.inUseSkipped()))
            .toList(),
        result.emptyEpisodeCount());
  }

  /** 쿠팡플레이 붙이기 — 미리보기의 모은 결과를 그대로 올린다. */
  @PostMapping(
      path = "/{cowatchTitleId}/coupang-play-titles",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CoupangPlayCollectResponse coupangPlayAttach(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody CoupangPlayTitlesRequest request,
      @AuthenticatedAdmin String actorName) {
    return CowatchResponses.coupangPlayCollect(
        cowatchCoupangPlayService.attach(
            new AttachCoupangPlayTitlesCommand(
                cowatchTitleId, request.titles(), request.extensionVersion(), actorName)));
  }

  /** 쿠팡플레이 다시 수집. */
  @PostMapping(
      path = "/{cowatchTitleId}/coupang-play-refresh",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CoupangPlayCollectResponse coupangPlayRefresh(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody CoupangPlayRefreshRequest request,
      @AuthenticatedAdmin String actorName) {
    return CowatchResponses.coupangPlayCollect(
        cowatchCoupangPlayService.refresh(
            new RefreshCoupangPlayCommand(
                cowatchTitleId, request.collected(), request.extensionVersion(), actorName)));
  }

  /** 쿠팡플레이 다시 수집 실패 보고. */
  @PostMapping(
      path = "/{cowatchTitleId}/coupang-play-refresh-failures",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchTitleWriteResponse reportCoupangPlayRefreshFailure(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody CoupangPlayRefreshFailureRequest request,
      @AuthenticatedAdmin String actorName) {
    return new CowatchTitleWriteResponse(
        CowatchResponses.title(
            cowatchCoupangPlayService.reportRefreshFailure(
                new ReportCoupangPlayRefreshFailureCommand(
                    cowatchTitleId,
                    request.code(),
                    request.reason(),
                    request.coupangPlayTitleId(),
                    request.extensionVersion(),
                    actorName))));
  }

  /** 쿠팡플레이 링크 직접 넣기. */
  @PutMapping(
      path = "/{cowatchTitleId}/episodes/{cowatchEpisodeId}/coupang-play-link",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public CowatchTitleWriteResponse setCoupangPlayLink(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @RequestBody CoupangPlayLinkRequest request,
      @AuthenticatedAdmin String actorName) {
    return new CowatchTitleWriteResponse(
        CowatchResponses.title(
            cowatchCoupangPlayService.setLink(
                new SetCoupangPlayLinkCommand(
                    cowatchTitleId,
                    cowatchEpisodeId,
                    request.videoId(),
                    request.ownerCoupangPlayTitleId(),
                    request.runtimeSec(),
                    request.extensionVersion(),
                    actorName))));
  }
}
