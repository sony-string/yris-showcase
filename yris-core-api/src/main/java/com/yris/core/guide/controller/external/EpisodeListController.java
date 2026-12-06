package com.yris.core.guide.controller.external;

import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.guide.dto.api.external.request.EpisodeListRequest;
import com.yris.core.guide.dto.api.external.response.EpisodeListItemResponse;
import com.yris.core.guide.dto.api.external.response.EpisodeListResponse;
import com.yris.core.guide.dto.api.external.response.EpisodePointResponse;
import com.yris.core.guide.dto.api.external.response.EpisodeSeasonResponse;
import com.yris.core.guide.dto.interdomain.query.EpisodeListQuery;
import com.yris.core.guide.dto.interdomain.result.EpisodeListResult;
import com.yris.core.guide.service.EpisodeListService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 회차 목록 조회 — 회차 선택 모달의 on-demand 조회 (SPEC-FDH-26-episode-dialog ED-d).
 *
 * <p><b>무인증 공개</b>가 계약이다: 회차 번호·제목은 게이팅 노출 예외(D-22 · C-1 예외)이고, 가이드 조회와 달리 이력 부수효과도 없어
 * Authorization 헤더를 아예 보지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class EpisodeListController {

  /** 회차 고르기 모달을 연 화면 — 이 밖의 값은 기록하지 않는다(정확히 일치할 때만). */
  private static final Set<String> OPEN_FROM_VALUES =
      Set.of("home", "anime_list", "guide_header", "guide_pager", "guide_banner");

  private final EpisodeListService episodeListService;

  /**
   * @param openFrom 모달을 연 화면 — 이용 사건 기록에만 쓴다. 조회와 응답은 이 값과 무관하다
   */
  @GetMapping("/v1/anime/{animeId}/episodes")
  EpisodeListResponse getEpisodes(
      @PathVariable @Positive long animeId,
      @Valid EpisodeListRequest request,
      @RequestHeader(name = YrisHeaders.OPEN_FROM, required = false) String openFrom) {
    EpisodeListResult result =
        episodeListService.load(new EpisodeListQuery(animeId, request.lang()));
    EpisodeListResponse response = toResponse(result);
    UsageEvents.record(
        UsageEvent.of(UsageEventType.EPISODE_PICKER_OPEN)
            .with("anime_id", animeId)
            .with(
                "open_from",
                openFrom != null && OPEN_FROM_VALUES.contains(openFrom) ? openFrom : null));
    return response;
  }

  private static EpisodeListResponse toResponse(EpisodeListResult result) {
    return new EpisodeListResponse(
        result.seasons().stream()
            .map(
                season ->
                    new EpisodeSeasonResponse(
                        season.seasonNumber(),
                        season.episodes().stream()
                            .map(
                                episode ->
                                    new EpisodeListItemResponse(
                                        episode.episodeNumber(),
                                        episode.title(),
                                        episode.absoluteNumber(),
                                        episode.episodeId(),
                                        episode.displayEpisodeNumber()))
                            .toList()))
            .toList(),
        result.publishedCeiling() == null
            ? null
            : new EpisodePointResponse(
                result.publishedCeiling().seasonNumber(),
                result.publishedCeiling().episodeNumber()));
  }
}
