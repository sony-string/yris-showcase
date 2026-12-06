package com.yris.admin.cowatchbot.controller.external;

import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotDetailBody;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotDetailResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotEventListResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotListResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotServerOnlyResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotServerResponse;
import com.yris.admin.cowatchbot.dto.api.external.response.CowatchBotSummaryResponse;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotDetailResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotEventsResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotListResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotServerResult;
import com.yris.admin.cowatchbot.dto.interdomain.result.CowatchBotSummaryResult;

/** 서비스 결과 → 응답 DTO(ARCH-FDH-307 §5 ①). 칸을 옮겨 담기만 한다. */
final class CowatchBotResponses {

  private CowatchBotResponses() {}

  static CowatchBotListResponse list(CowatchBotListResult result) {
    return new CowatchBotListResponse(
        server(result.botServer()),
        result.runningCount(),
        result.items().stream().map(CowatchBotResponses::summary).toList());
  }

  static CowatchBotDetailBody detailBody(CowatchBotDetailResult result) {
    if (result.summary() == null) {
      return new CowatchBotServerOnlyResponse(server(result.botServer()));
    }
    return detail(result);
  }

  static CowatchBotDetailResponse detail(CowatchBotDetailResult result) {
    CowatchBotDetailResult.Settings settings = result.settings();
    CowatchBotDetailResult.WaitNotice notice = settings.waitNotice();
    return new CowatchBotDetailResponse(
        server(result.botServer()),
        summary(result.summary()),
        new CowatchBotDetailResponse.Settings(
            settings.cowatchTitleId(),
            settings.startCowatchEpisodeId(),
            settings.endCowatchEpisodeId(),
            settings.roomTitle(),
            settings.reopenAfterFinal(),
            settings.endTrimSec(),
            new CowatchBotDetailResponse.WaitNotice(
                notice.leadSec(), notice.nextEpisodeText(), notice.finalEpisodeText()),
            settings.provider()),
        result.configVersion(),
        result.createdAt(),
        result.createdBy(),
        result.updatedAt(),
        result.updatedBy());
  }

  static CowatchBotEventListResponse events(CowatchBotEventsResult result) {
    return new CowatchBotEventListResponse(
        server(result.botServer()),
        result.items().stream()
            .map(
                event ->
                    new CowatchBotEventListResponse.Event(
                        event.seq(), event.type(), event.occurredAt(), event.detail()))
            .toList());
  }

  private static CowatchBotServerResponse server(CowatchBotServerResult server) {
    return new CowatchBotServerResponse(
        server.reachable(), server.instanceId(), server.startedAt());
  }

  private static CowatchBotSummaryResponse summary(CowatchBotSummaryResult summary) {
    CowatchBotSummaryResult.Run run = summary.run();
    return new CowatchBotSummaryResponse(
        summary.botId(),
        new CowatchBotSummaryResponse.Account(
            summary.account().uid(),
            summary.account().nickname(),
            summary.account().nicknameCode()),
        new CowatchBotSummaryResponse.Title(
            summary.title().cowatchTitleId(), summary.title().titleKo()),
        new CowatchBotSummaryResponse.Range(
            episode(summary.range().start()), episode(summary.range().end())),
        summary.playableCount(),
        summary.roomTitle(),
        new CowatchBotSummaryResponse.Run(
            run.status(),
            run.endReason(),
            run.startedAt(),
            run.endedAt(),
            run.lastReportAt(),
            run.configVersion(),
            run.pendingConfigVersion(),
            progress(run.progress())));
  }

  private static CowatchBotSummaryResponse.Progress progress(
      CowatchBotSummaryResult.Progress progress) {
    if (progress == null) {
      return null;
    }
    return new CowatchBotSummaryResponse.Progress(
        progress.roomId(),
        progress.roomTitle(),
        progress.roomOpenedAt(),
        episode(progress.episode()),
        episode(progress.nextEpisode()),
        progress.positionMs(),
        progress.episodeLengthMs(),
        progress.viewerCount(),
        progress.roundIndex(),
        progress.roundTotal(),
        progress.connection());
  }

  private static CowatchBotSummaryResponse.Episode episode(
      CowatchBotSummaryResult.Episode episode) {
    if (episode == null) {
      return null;
    }
    return new CowatchBotSummaryResponse.Episode(
        episode.cowatchEpisodeId(),
        episode.seasonNumber(),
        episode.episodeNumber(),
        episode.titleKo());
  }
}
