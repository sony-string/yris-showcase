package com.yris.core.anime.controller.external;

import com.yris.core.anime.dto.api.external.request.AnimeListRequest;
import com.yris.core.anime.dto.api.external.response.AnimeCardResponse;
import com.yris.core.anime.dto.api.external.response.AnimeListResponse;
import com.yris.core.anime.dto.api.external.response.RecentViewResponse;
import com.yris.core.anime.dto.interdomain.query.AnimeListQuery;
import com.yris.core.anime.dto.interdomain.result.AnimeCardResult;
import com.yris.core.anime.service.AnimeListService;
import com.yris.core.common.exception.UnauthenticatedException;
import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.common.web.YrisHeaders;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 게시 작품 목록·검색 경계 — <strong>선택적 인증</strong>이다.
 *
 * <p>헤더 부재 = 200 익명({@code recentView} 전부 null). <strong>헤더가 있으나 식별 실패 = 401</strong> — 만료를 익명으로
 * 흡수하면 공용 fetch 래퍼의 refresh 트리거(401 유일)가 영영 발화하지 않아 로그인 사용자가 최근 조회를 잃은 채 자기 회복하지 못한다(ARCH §5 ·
 * SPEC-FDH-27-entry E-e). 가이드 조회(fail-open)와 계약이 갈리는 것은 의도다 — 그쪽은 열람 우선, 이쪽은 판정 정확성 우선.
 */
@RestController
public class AnimeController {

  /** 랜딩 포스터용 목록 — 작품 목록 사건 대신 랜딩 사건을 남긴다. */
  private static final String ENTRY_LANDING = "landing";

  /** 문의 양식의 작품 검색 — 사람이 작품 목록을 본 것이 아니라 사건을 남기지 않는다. */
  private static final String ENTRY_INQUIRY_LOOKUP = "inquiry_lookup";

  /** 티어표 홍보 띠의 가이드 유무 확인 — 사람이 작품 목록을 본 것이 아니라 사건을 남기지 않는다. */
  private static final String ENTRY_TIER_PROMO = "tier_promo";

  private final AnimeListService animeListService;

  public AnimeController(AnimeListService animeListService) {
    this.animeListService = animeListService;
  }

  /**
   * 게시 작품 목록 — {@code q}가 있으면 서버 매칭으로 좁히고, 인증돼 있으면 {@code recentView}를 동봉한다. 작품별 가이드 열람 가능
   * 여부({@code hasViewableGuide})는 인증과 무관하게 싣는다.
   *
   * @param request 표시 언어(필수)·검색어(선택). 검증이 웹 경계라 잘못된 {@code lang}·과장 {@code q}는 조회 전에 400으로 끊긴다.
   * @param userId 인증 필터가 식별한 내부 id — 값이 없으면 익명이다.
   * @param authorization 헤더 원문 — 존재하는데 식별이 비었을 때 401을 가르는 용도로만 쓴다(E-e).
   * @param entry 이 목록을 부른 화면 — 이용 사건 기록에만 쓴다. 조회와 응답은 이 값과 무관하다
   */
  @GetMapping("/v1/anime")
  AnimeListResponse getAnime(
      @Valid AnimeListRequest request,
      @AuthenticatedUser Optional<Long> userId,
      @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
      @RequestHeader(name = YrisHeaders.ENTRY, required = false) String entry) {
    if (authorization != null && userId.isEmpty()) {
      throw new UnauthenticatedException("액세스 토큰 검증에 실패했습니다.");
    }
    AnimeListQuery query = new AnimeListQuery(request.lang(), request.q(), userId.orElse(null));
    List<AnimeCardResult> results = animeListService.findPublishedAnime(query);
    recordListed(request, entry, results.size());
    return toResponse(results);
  }

  /** 검색어가 있으면 검색 사건이다 — 구두점만 있어 서버가 전량을 돌려준 경우도 검색이다. 검색어 원문은 어느 칸에도 싣지 않는다. */
  private static void recordListed(AnimeListRequest request, String entry, int resultCount) {
    if (ENTRY_INQUIRY_LOOKUP.equals(entry) || ENTRY_TIER_PROMO.equals(entry)) {
      return;
    }
    if (ENTRY_LANDING.equals(entry)) {
      UsageEvents.record(UsageEvent.of(UsageEventType.LANDING_VIEW).with("lang", request.lang()));
      return;
    }
    boolean searched = request.q() != null && !request.q().strip().isEmpty();
    UsageEvents.record(
        UsageEvent.of(searched ? UsageEventType.ANIME_LIST_SEARCH : UsageEventType.ANIME_LIST_VIEW)
            .with("result_count", resultCount)
            .with("lang", request.lang()));
  }

  /** 도메인 계약 → 웹 경계 DTO. 방향을 반대로 두면 {@code dto.api}가 {@code dto.interdomain}에 의존해 레이어가 뒤집힌다. */
  private static AnimeListResponse toResponse(List<AnimeCardResult> results) {
    return new AnimeListResponse(
        results.stream()
            .map(
                item ->
                    new AnimeCardResponse(
                        item.animeId(),
                        item.title(),
                        item.coverAssetUrl(),
                        item.genreCode(),
                        item.totalEpisodes(),
                        item.recentView() == null
                            ? null
                            : new RecentViewResponse(
                                item.recentView().seasonNumber(),
                                item.recentView().episodeNumber()),
                        item.hasViewableGuide(),
                        item.listBadge()))
            .toList());
  }
}
