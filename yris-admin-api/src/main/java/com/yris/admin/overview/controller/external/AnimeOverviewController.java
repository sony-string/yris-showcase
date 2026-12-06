package com.yris.admin.overview.controller.external;

import com.yris.admin.overview.dto.api.external.response.AnimeProgressResponse;
import com.yris.admin.overview.dto.api.external.response.AnimeRegistrationSettingsResponse;
import com.yris.admin.overview.dto.api.external.response.BlockingSignalsResponse;
import com.yris.admin.overview.dto.api.external.response.JobListResponse;
import com.yris.admin.overview.dto.api.external.response.PendingCommandListResponse;
import com.yris.admin.overview.dto.interdomain.query.PendingCommandQuery;
import com.yris.admin.overview.dto.interdomain.result.AnimeProgressResult;
import com.yris.admin.overview.dto.interdomain.result.BlockingSignalsResult;
import com.yris.admin.overview.dto.interdomain.result.JobHistoryResult;
import com.yris.admin.overview.dto.interdomain.result.PendingCommandsResult;
import com.yris.admin.overview.dto.interdomain.result.RegistrationSettingsResult;
import com.yris.admin.overview.service.AnimeOverviewService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 작품 개요 탭 조회 다섯의 HTTP 경계 — <strong>화면 영역과 1:1</strong>이다.
 *
 * <p>영역이 자기 조회 하나로 완결되므로 한 영역의 실패가 다른 영역을 끌어내리지 않는다. 겹치는 값(발주 잠금 판정)은 양쪽에 싣되 원천이 하나라 두 응답이 어긋나지
 * 않는다.
 *
 * <p>경로가 단수 {@code anime}인 것은 그 낱말이 불가산 명사라서다 — 복수 명사 규약의 명시 예외이며, 식별자 이름을 단수로 못박은 용어집과 정합한다.
 *
 * <p><strong>대상 뷰 파라미터를 문자열로 받는다.</strong> 형태를 프레임워크에 맡기면 «형식이 틀렸다»가 카탈로그 밖 오류로 덮여, 화면이 사유를 고를 수
 * 없다. 같은 이유로 {@code required = false}다 — 부재를 프레임워크가 거절하면 «생략 = 좁히지 않음»이라는 계약이 성립하지 않는다.
 */
@RestController
@RequestMapping("/v1/anime")
public class AnimeOverviewController {

  private final AnimeOverviewService animeOverviewService;

  public AnimeOverviewController(AnimeOverviewService animeOverviewService) {
    this.animeOverviewService = animeOverviewService;
  }

  /** 히어로 — 실행 이력이 없는 작품이면 표시명만 서고 나머지는 비거나 0이다. */
  @GetMapping("/{animeId}/progress")
  public AnimeProgressResponse progress(@PathVariable long animeId) {
    AnimeProgressResult result = animeOverviewService.progress(animeId);
    return new AnimeProgressResponse(
        result.displayTitle(),
        result.jobCount(),
        result.progressedThrough(),
        result.latestJob() == null
            ? null
            : new AnimeProgressResponse.LatestJob(
                result.latestJob().jobType(),
                result.latestJob().status(),
                result.latestJob().traceUrl()));
  }

  /** 등록 설정 카드 — 읽기 전용이다. 고치는 표면은 등록 화면이 소유한다. */
  @GetMapping("/{animeId}/registration")
  public AnimeRegistrationSettingsResponse registration(@PathVariable long animeId) {
    RegistrationSettingsResult result = animeOverviewService.registration(animeId);
    return new AnimeRegistrationSettingsResponse(
        result.wikiEntrypoint(),
        result.sourceToggles() == null
            ? null
            : new AnimeRegistrationSettingsResponse.SourceToggles(
                result.sourceToggles().subs(), result.sourceToggles().anilistImage()),
        result.anilistMediaIds() == null
            ? null
            : result.anilistMediaIds().stream()
                .map(
                    mediaId ->
                        new AnimeRegistrationSettingsResponse.AnilistMediaId(
                            mediaId.season(), mediaId.mediaId()))
                .toList(),
        result.tmdbSeriesId(),
        result.blockSelection(),
        result.musicSource(),
        result.withdrawnAt(),
        result.withdrawnBy(),
        result.useSubtitle(),
        new AnimeRegistrationSettingsResponse.SubtitleBasis(
            result.subtitleBasis().ordinals(), result.subtitleBasis().fromOrdinal()));
  }

  /** 차단 배너 — 둘 다 0이어도 200이다. 배너를 숨기는 것은 화면 몫이다. */
  @GetMapping("/{animeId}/blocking-signals")
  public BlockingSignalsResponse blockingSignals(@PathVariable long animeId) {
    BlockingSignalsResult result = animeOverviewService.blockingSignals(animeId);
    return new BlockingSignalsResponse(
        result.subtitleMappingUnresolvedCount(), result.subtitleAbsenceUnconfirmedCount());
  }

  /**
   * 미소화 명령 카드.
   *
   * @param viewKey 좁힐 대상 뷰. 생략하면 그 작품의 미소화 명령 전량이다
   */
  @GetMapping("/{animeId}/pending-commands")
  public PendingCommandListResponse pendingCommands(
      @PathVariable long animeId,
      @RequestParam(name = "viewKey", required = false) String viewKey) {
    PendingCommandsResult result =
        animeOverviewService.pendingCommands(new PendingCommandQuery(animeId, viewKey));
    return new PendingCommandListResponse(
        result.items().stream().map(AnimeOverviewController::toPendingCommand).toList(),
        result.hasActiveJob());
  }

  /** 실행 이력 — 전량이 시간 역순으로 온다. */
  @GetMapping("/{animeId}/jobs")
  public JobListResponse jobs(@PathVariable long animeId) {
    JobHistoryResult result = animeOverviewService.jobs(animeId);
    return new JobListResponse(
        result.items().stream().map(AnimeOverviewController::toJobRow).toList());
  }

  private static PendingCommandListResponse.PendingCommand toPendingCommand(
      PendingCommandsResult.Item item) {
    PendingCommandsResult.SourceFact fact = item.sourceFact();
    PendingCommandsResult.DigestFailure failure = item.digestFailure();
    return new PendingCommandListResponse.PendingCommand(
        item.commandId().toString(),
        item.commandType(),
        item.targetLabel(),
        item.createdAt(),
        item.actorName(),
        fact == null
            ? null
            : new PendingCommandListResponse.SourceFact(
                fact.blockType(),
                fact.foldKey(),
                fact.episodeOrdinal(),
                fact.factPath(),
                fact.itemDigest(),
                fact.action(),
                fact.scope()),
        failure == null
            ? null
            : new PendingCommandListResponse.DigestFailure(failure.kind(), failure.failedAt()));
  }

  private static JobListResponse.JobRow toJobRow(JobHistoryResult.Item item) {
    return new JobListResponse.JobRow(
        item.jobId().toString(),
        item.jobType(),
        item.status(),
        item.stageStates(),
        item.failureReason(),
        toRange(item.requestedRange()),
        item.requestedIsEmpty(),
        toRange(item.effectiveRange()),
        item.effectiveIsEmpty(),
        item.traceUrl(),
        item.queuedAt(),
        item.cancelRequestedAt(),
        item.cancelRequestedBy());
  }

  private static JobListResponse.EpisodeRange toRange(JobHistoryResult.EpisodeRange range) {
    return range == null ? null : new JobListResponse.EpisodeRange(range.start(), range.end());
  }
}
