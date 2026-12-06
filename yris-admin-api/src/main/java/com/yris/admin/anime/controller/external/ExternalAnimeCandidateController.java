package com.yris.admin.anime.controller.external;

import com.yris.admin.anime.dto.api.external.response.ExternalAnimeCandidatesResponse;
import com.yris.admin.anime.dto.api.external.response.ExternalAnimeTitlesResponse;
import com.yris.admin.anime.dto.interdomain.query.ExternalAnimeCandidateQuery;
import com.yris.admin.anime.dto.interdomain.query.ExternalAnimeTitleQuery;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeCandidatesResult;
import com.yris.admin.anime.dto.interdomain.result.ExternalAnimeTitlesResult;
import com.yris.admin.anime.service.ExternalAnimeCandidateService;
import com.yris.admin.anime.service.ExternalAnimeTitleService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 외부 서비스에서 찾은 <strong>작품 식별자 후보</strong> 조회와, 고른 식별자의 <strong>작품 제목</strong> 불러오기.
 *
 * <p>경로가 «작품 후보»가 아니라 «외부 작품 식별자 후보»인 것은 주는 것이 실제로 그것이기 때문이다 — 파라미터도 제목이 아니라 검색어다. 후보의 표시 제목은
 * 비교용이고, 저장할 작품 제목은 고른 식별자로 따로 불러온다(스토리 결정 SD-16).
 *
 * <p>{@code /v1/anime} 아래가 아닌 것도 같은 이유다. 이 자원은 우리 작품이 아니라 <strong>남의 서비스에서 찾은 후보</strong>라 작품 하위
 * 자원이 아니다.
 */
@RestController
public class ExternalAnimeCandidateController {

  private final ExternalAnimeCandidateService externalAnimeCandidateService;
  private final ExternalAnimeTitleService externalAnimeTitleService;

  public ExternalAnimeCandidateController(
      ExternalAnimeCandidateService externalAnimeCandidateService,
      ExternalAnimeTitleService externalAnimeTitleService) {
    this.externalAnimeCandidateService = externalAnimeCandidateService;
    this.externalAnimeTitleService = externalAnimeTitleService;
  }

  /**
   * 검색어로 두 공급자의 후보를 한 응답에 받는다.
   *
   * <p>검색어를 {@code required = false}로 받는 것은 느슨함이 아니라 <strong>슬러그를 지키기 위해서</strong>다. 필수로 선언하면 부재를
   * Spring이 4xx로 처리하고, {@code GlobalExceptionHandler}가 그 {@code type}을 {@code invalid-request}로 덮어
   * 계약이 정한 {@code missing-required-field}가 응답에 나오지 않는다.
   */
  @GetMapping("/v1/external-anime-candidates")
  public ExternalAnimeCandidatesResponse search(
      @RequestParam(name = "query", required = false) String query) {
    return toResponse(externalAnimeCandidateService.search(new ExternalAnimeCandidateQuery(query)));
  }

  /**
   * 고른 식별자로 작품 제목을 불러온다 — AniList는 영어 제목, TMDB는 한국어 이름.
   *
   * <p>두 파라미터를 문자열로 받는 것은 검색어와 같은 이유다 — 숫자로 선언하면 형식 위반이 계약의 슬러그 대신 일괄 {@code invalid-request}로 덮이고,
   * 둘 다 없을 때의 {@code missing-required-field}도 나오지 않는다.
   */
  @GetMapping("/v1/external-anime-titles")
  public ExternalAnimeTitlesResponse titles(
      @RequestParam(name = "anilistMediaId", required = false) String anilistMediaId,
      @RequestParam(name = "tmdbSeriesId", required = false) String tmdbSeriesId) {
    ExternalAnimeTitlesResult result =
        externalAnimeTitleService.fetch(new ExternalAnimeTitleQuery(anilistMediaId, tmdbSeriesId));
    return new ExternalAnimeTitlesResponse(
        result.anilist() == null
            ? null
            : new ExternalAnimeTitlesResponse.AnilistTitle(
                result.anilist().status().name(), result.anilist().title()),
        result.tmdb() == null
            ? null
            : new ExternalAnimeTitlesResponse.TmdbTitle(
                result.tmdb().status().name(), result.tmdb().title()));
  }

  private static ExternalAnimeCandidatesResponse toResponse(ExternalAnimeCandidatesResult result) {
    return new ExternalAnimeCandidatesResponse(toBlock(result.anilist()), toBlock(result.tmdb()));
  }

  private static ExternalAnimeCandidatesResponse.ProviderBlock toBlock(
      ExternalAnimeCandidatesResult.ProviderBlock block) {
    return new ExternalAnimeCandidatesResponse.ProviderBlock(
        block.status().name(),
        block.candidates().stream().map(candidate -> toCandidate(candidate)).toList());
  }

  private static ExternalAnimeCandidatesResponse.Candidate toCandidate(
      ExternalAnimeCandidatesResult.Candidate candidate) {
    return new ExternalAnimeCandidatesResponse.Candidate(
        candidate.providerId(),
        candidate.title(),
        candidate.year(),
        candidate.format(),
        candidate.episodeCount(),
        candidate.isLiveAction(),
        candidate.conflict() == null
            ? null
            : new ExternalAnimeCandidatesResponse.Conflict(candidate.conflict().animeId()));
  }
}
