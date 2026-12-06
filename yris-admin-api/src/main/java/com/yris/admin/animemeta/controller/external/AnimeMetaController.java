package com.yris.admin.animemeta.controller.external;

import com.yris.admin.animemeta.dto.api.external.request.AnimeTitleCorrectionRequest;
import com.yris.admin.animemeta.dto.api.external.request.EpisodeTitleCorrectionRequest;
import com.yris.admin.animemeta.dto.api.external.request.SourceMappingConfirmRequest;
import com.yris.admin.animemeta.dto.api.external.response.AnimeMetaSummaryResponse;
import com.yris.admin.animemeta.dto.api.external.response.EpisodeApplyResponse;
import com.yris.admin.animemeta.dto.api.external.response.EpisodeMetaListResponse;
import com.yris.admin.animemeta.dto.api.external.response.SourceMappingListResponse;
import com.yris.admin.animemeta.dto.interdomain.command.ConfirmSourceMappingCommand;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectAnimeTitleCommand;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectEpisodeTitleCommand;
import com.yris.admin.animemeta.dto.interdomain.result.AnimeMetaSummaryResult;
import com.yris.admin.animemeta.dto.interdomain.result.AnimeMetaTitleResult;
import com.yris.admin.animemeta.dto.interdomain.result.EpisodeApplyResult;
import com.yris.admin.animemeta.dto.interdomain.result.EpisodeMetaListResult;
import com.yris.admin.animemeta.dto.interdomain.result.SourceMappingListResult;
import com.yris.admin.animemeta.service.AnimeMetaService;
import com.yris.admin.common.security.AuthenticatedAdmin;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「작품 회차 메타」 탭의 HTTP 경계 — 조회 3종과 쓰기 4종.
 *
 * <p>경로 앞머리를 {@code /v1/anime/{animeId}/metadata}로 묶는다. 한 탭의 조립 표면이라 URL 네이밍의 예외 둘을 함께 쓴다 — {@code
 * anime}는 불가산 명사라 단수이고, {@code metadata}도 그렇다.
 *
 * <p>수행자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}). 바디로 받으면 누구든 남의 이름으로 계약의 감사 열을
 * 채울 수 있다. 세션이 없으면 인증 인터셉터가 401로 막으므로 여기에는 그 분기가 없다.
 *
 * <p>검증을 컨트롤러가 하지 않는다 — 애노테이션 검증에 맡기면 프레임워크가 만든 4xx가 되어 오류 카탈로그의 {@code detail}이 응답에 나오지 않는다. 화면이 그
 * 문면으로 어느 항목이 걸렸는지 그리므로 검증은 service가 진다.
 *
 * <p>쓰기 3종의 성공 응답이 빈 바디인 것은 화면이 성공 시 그 작품의 조회 3종을 무효화해 다시 읽기 때문이다. 응답에 값을 실어도 화면이 쓰지 않는다.
 */
@RestController
@RequestMapping("/v1/anime/{animeId}/metadata")
public class AnimeMetaController {

  private final AnimeMetaService animeMetaService;

  public AnimeMetaController(AnimeMetaService animeMetaService) {
    this.animeMetaService = animeMetaService;
  }

  /** 탭 상단 한 장 — 제목 4축·잔량 3종·반영 실행 가능 여부. */
  @GetMapping
  public AnimeMetaSummaryResponse summary(@PathVariable long animeId) {
    AnimeMetaSummaryResult result = animeMetaService.summary(animeId);
    return new AnimeMetaSummaryResponse(
        new AnimeMetaSummaryResponse.Titles(
            toTitle(result.titleKo()),
            result.titleNative(),
            result.titleRomaji(),
            result.titleEnglish(),
            result.englishServing(),
            result.englishDiverged()),
        new AnimeMetaSummaryResponse.Pending(
            result.pending().titleKoMissing(),
            result.pending().notApplied(),
            result.pending().sourceMappingUnresolved()),
        result.applyAvailable());
  }

  /** 작품 한국어 제목 교정 — 파이프라인과 서빙 양쪽에 쓴다. */
  @PutMapping(path = "/title-ko", consumes = MediaType.APPLICATION_JSON_VALUE)
  public void correctTitleKo(
      @PathVariable long animeId,
      @RequestBody AnimeTitleCorrectionRequest request,
      @AuthenticatedAdmin String actorName) {
    animeMetaService.correctAnimeTitle(
        new CorrectAnimeTitleCommand(animeId, request.value(), actorName));
  }

  /** 회차 목록 — 두 축과 반영 상태, 전량. 쪽 나누기 파라미터가 없다. */
  @GetMapping("/episodes")
  public EpisodeMetaListResponse episodes(@PathVariable long animeId) {
    EpisodeMetaListResult result = animeMetaService.episodes(animeId);
    return new EpisodeMetaListResponse(
        result.items().stream().map(AnimeMetaController::toEpisode).toList(),
        result.totalCount(),
        result.pendingCount());
  }

  /**
   * 회차 제목 한 칸 교정 — 한 요청이 한 칸을 확정한다.
   *
   * <p>회차 번호가 정수가 아니면 여기 닿기 전에 프레임워크가 막고, 그 응답의 {@code type}은 전역 어드바이스가 {@code invalid-request}로
   * 덮는다 — 형식 위반의 슬러그가 서버 어느 층에서 나오든 하나다.
   */
  @PutMapping(path = "/episodes/{episodeOrdinal}", consumes = MediaType.APPLICATION_JSON_VALUE)
  public void correctEpisodeTitle(
      @PathVariable long animeId,
      @PathVariable int episodeOrdinal,
      @RequestBody EpisodeTitleCorrectionRequest request,
      @AuthenticatedAdmin String actorName) {
    animeMetaService.correctEpisodeTitle(
        new CorrectEpisodeTitleCommand(
            animeId, episodeOrdinal, request.field(), request.value(), actorName));
  }

  /**
   * 수집분 서빙 반영 — 작품 단위 일괄, 행별 결과를 돌려준다.
   *
   * <p>바디를 받지 않는다. 대상은 서버가 두 표면을 맞춰 고르므로 화면이 지목할 것이 없고, 수행자도 넘기지 않는다 — 서빙 축에 감사 열이 없어 남길 자리가 없다(계약을
   * 부르는 교정·확정과 갈리는 지점이다).
   */
  @PostMapping("/episodes/apply")
  public EpisodeApplyResponse apply(@PathVariable long animeId) {
    EpisodeApplyResult result = animeMetaService.apply(animeId);
    return new EpisodeApplyResponse(
        result.results().stream()
            .map(
                row ->
                    new EpisodeApplyResponse.Row(row.episodeOrdinal(), row.outcome(), row.reason()))
            .toList());
  }

  /** 소스 매핑 목록 — 붙은 것과 검수 필요를 함께, 행마다 소화 대기까지. 전량이다. */
  @GetMapping("/source-mappings")
  public SourceMappingListResponse sourceMappings(@PathVariable long animeId) {
    SourceMappingListResult result = animeMetaService.sourceMappings(animeId);
    return new SourceMappingListResponse(
        result.items().stream().map(AnimeMetaController::toSourceMapping).toList(),
        result.totalCount());
  }

  /**
   * 소스 항목의 통산 회차 확정 — 명령 적재다.
   *
   * <p>소스측 키는 경로가, 소스 어댑터 이름은 바디가 나른다. 확정 대상이 세 값(작품·소스·소스측 키)인데 소스 이름은 경로 세그먼트로 쓰기에 문자 구성이 자유롭다.
   */
  @PostMapping(
      path = "/source-mappings/{sourceKey}/confirm",
      consumes = MediaType.APPLICATION_JSON_VALUE)
  public void confirmSourceMapping(
      @PathVariable long animeId,
      @PathVariable String sourceKey,
      @RequestBody SourceMappingConfirmRequest request,
      @AuthenticatedAdmin String actorName) {
    animeMetaService.confirmSourceMapping(
        new ConfirmSourceMappingCommand(
            animeId, request.source(), sourceKey, request.episodeOrdinal(), actorName));
  }

  private static AnimeMetaSummaryResponse.Title toTitle(AnimeMetaTitleResult title) {
    return new AnimeMetaSummaryResponse.Title(title.value(), title.provenance());
  }

  private static EpisodeMetaListResponse.Episode toEpisode(EpisodeMetaListResult.Episode episode) {
    return new EpisodeMetaListResponse.Episode(
        episode.episodeOrdinal(),
        new EpisodeMetaListResponse.CollectedTitles(
            toTitle(episode.collectedEn()), toTitle(episode.collectedKo())),
        new EpisodeMetaListResponse.ServingTitles(episode.servingEn(), episode.servingKo()),
        episode.applyState());
  }

  private static SourceMappingListResponse.SourceMapping toSourceMapping(
      SourceMappingListResult.SourceMapping row) {
    return new SourceMappingListResponse.SourceMapping(
        row.source(),
        row.sourceKey(),
        row.mappingState(),
        row.episodeOrdinal(),
        row.marker(),
        row.correctionChannel(),
        row.sourceTitleEn(),
        row.sourceTitleKo(),
        row.sourceAirDate(),
        row.commandPending(),
        row.pendingOrdinal());
  }
}
