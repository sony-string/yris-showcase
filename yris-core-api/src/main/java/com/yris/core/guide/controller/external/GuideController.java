package com.yris.core.guide.controller.external;

import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.common.web.VisitorIdSource;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.guide.dto.api.external.request.GuideViewRequest;
import com.yris.core.guide.dto.api.external.response.EpisodeLinkResponse;
import com.yris.core.guide.dto.api.external.response.EpisodePointResponse;
import com.yris.core.guide.dto.api.external.response.GuideAnimeResponse;
import com.yris.core.guide.dto.api.external.response.GuideBlockResponse;
import com.yris.core.guide.dto.api.external.response.GuideEpisodeResponse;
import com.yris.core.guide.dto.api.external.response.GuideResponse;
import com.yris.core.guide.dto.interdomain.query.GuideViewQuery;
import com.yris.core.guide.dto.interdomain.result.EpisodeLinkResult;
import com.yris.core.guide.dto.interdomain.result.GuideViewResult;
import com.yris.core.guide.exception.GuideNotFoundException;
import com.yris.core.guide.service.GuideService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 가이드 조회 — 이 화면의 유일한 읽기 엔드포인트다 (ARCH-FDH-7 §5.1 · LD-1).
 *
 * <p><b>optional 인증</b>: 토큰이 없거나 무효면 익명 조회로 강등하고 부수효과만 생략한다 — 401을 내지 않는다(FR-2 · NFR-4 fail-open).
 * {@code Optional<Long>} 파라미터가 그 계약이다({@code AuthenticatedUserArgumentResolver}).
 *
 * <p>경로가 {@code anime} 단수인 것은 backend/api.md URL 네이밍 예외 ②(불가산 명사)다.
 */
@RestController
@RequiredArgsConstructor
public class GuideController {

  /** 가이드에 들어온 경로 — 이 밖의 값은 기록하지 않는다(정확히 일치할 때만). */
  private static final Set<String> ENTRY_VALUES =
      Set.of(
          "picker_list",
          "picker_finder",
          "pager_prev",
          "pager_next",
          "resume_redirect",
          "login_return");

  private static final String OUTCOME_OK = "ok";
  private static final String OUTCOME_NOT_YET = "not_yet";
  private static final String OUTCOME_NOT_FOUND = "not_found";

  private final GuideService guideService;

  /**
   * 응답한 조회마다 이용 사건을 한 건 남긴다 — 블록이 있으면 정상, 블록이 0개(게시 상한 너머·노출 구성 없음)면 아직 없음, 404면 없는 화다. 404 사유는 싣지
   * 않는다.
   *
   * <p>정상 조회는 지금 많이 보는 가이드의 조회 집계에도 남는다(SPEC-FDH-401 §3 — 남기는 일은 {@code GuideService}가 진다). 비회원은
   * 쿠키·헤더로 돌아온 방문자 번호만 센다 — 이번 요청에서 새로 만든 번호는 쿠키를 지키지 않는 봇일 수 있다.
   *
   * @param entry 들어온 경로 — 이용 사건 기록에만 쓴다. 조회와 응답은 이 값과 무관하다
   */
  @GetMapping("/v1/anime/{animeId}/guide")
  GuideResponse getGuide(
      @PathVariable @Positive long animeId,
      @Valid GuideViewRequest request,
      @AuthenticatedUser Optional<Long> userId,
      @RequestHeader(name = YrisHeaders.ENTRY, required = false) String entry,
      @RequestAttribute(value = YrisHeaders.VISITOR_ID_ATTRIBUTE, required = false) UUID visitorId,
      @RequestAttribute(value = YrisHeaders.VISITOR_SOURCE_ATTRIBUTE, required = false)
          VisitorIdSource visitorSource) {
    GuideViewResult result;
    try {
      result =
          guideService.load(
              new GuideViewQuery(
                  animeId,
                  request.season(),
                  request.episode(),
                  request.lang(),
                  userId.orElse(null),
                  visitorSource == null || visitorSource == VisitorIdSource.NEW
                      ? null
                      : visitorId));
    } catch (GuideNotFoundException notFound) {
      recordViewed(animeId, request, OUTCOME_NOT_FOUND, entry);
      throw notFound;
    }
    GuideResponse response = toResponse(result);
    recordViewed(animeId, request, result.blocks().isEmpty() ? OUTCOME_NOT_YET : OUTCOME_OK, entry);
    return response;
  }

  private static void recordViewed(
      long animeId, GuideViewRequest request, String outcome, String entry) {
    UsageEvents.record(
        UsageEvent.of(UsageEventType.GUIDE_VIEW)
            .with("anime_id", animeId)
            .with("season", request.season())
            .with("episode", request.episode())
            .with("outcome", outcome)
            .with("entry", entry != null && ENTRY_VALUES.contains(entry) ? entry : null));
  }

  private static GuideResponse toResponse(GuideViewResult result) {
    return new GuideResponse(
        new GuideAnimeResponse(
            result.anime().animeId(),
            result.anime().title(),
            result.anime().coverAssetUrl(),
            result.anime().totalEpisodes(),
            result.anime().genreCode()),
        new GuideEpisodeResponse(
            result.episode().seasonNumber(),
            result.episode().episodeNumber(),
            result.episode().title(),
            toResponse(result.episode().prev()),
            toResponse(result.episode().next())),
        new EpisodePointResponse(
            result.publishedCeiling().seasonNumber(), result.publishedCeiling().episodeNumber()),
        result.blocks().stream()
            .map(block -> new GuideBlockResponse(block.type(), block.view(), block.fillerOverlay()))
            .toList());
  }

  private static EpisodeLinkResponse toResponse(EpisodeLinkResult link) {
    return link == null
        ? null
        : new EpisodeLinkResponse(link.seasonNumber(), link.episodeNumber(), link.title());
  }
}
