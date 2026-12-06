package com.yris.admin.animemeta.controller.external;

import com.yris.admin.animemeta.dto.api.external.request.SeasonDisplayStartRequest;
import com.yris.admin.animemeta.dto.api.external.response.SeasonDisplayListResponse;
import com.yris.admin.animemeta.dto.interdomain.command.UpdateSeasonDisplayStartCommand;
import com.yris.admin.animemeta.dto.interdomain.result.SeasonDisplayListResult;
import com.yris.admin.animemeta.service.SeasonDisplayService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「회차」 탭 맨 위 「시즌 표시 번호」 영역의 HTTP 경계 — 조회 1종과 저장 1종(SPEC-FDH-371-api · ARCH-FDH-371 §5).
 *
 * <p>같은 탭의 {@link AnimeMetaController}와 경로를 나눈 것은 리소스가 다르기 때문이다 — 그쪽은 파이프라인 수집분과 서빙 제목을 맞추는 {@code
 * metadata}이고, 이쪽은 서빙 축 시즌 행이다. 시즌은 작품의 서브리소스라 경로에 작품이 함께 있다.
 *
 * <p>검증을 컨트롤러가 하지 않는다 — 바디 판정은 service가 진다({@link AnimeMetaController}와 같은 이유).
 */
@RestController
@RequestMapping("/v1/anime/{animeId}/seasons")
public class SeasonDisplayController {

  private final SeasonDisplayService seasonDisplayService;

  public SeasonDisplayController(SeasonDisplayService seasonDisplayService) {
    this.seasonDisplayService = seasonDisplayService;
  }

  /** 적재된 시즌 전량과 회차마다 세 번호(통산·시즌 안·표시). */
  @GetMapping
  public SeasonDisplayListResponse list(@PathVariable long animeId) {
    return new SeasonDisplayListResponse(
        seasonDisplayService.list(animeId).seasons().stream()
            .map(SeasonDisplayController::toSeason)
            .toList());
  }

  /** 시작 번호 저장 — 바뀐 시즌 한 줄을 돌려준다. 화면은 저장 뒤 시즌 조회를 다시 읽어 병기 표를 함께 바꾼다. */
  @PutMapping(path = "/{seasonNumber}/display-start", consumes = MediaType.APPLICATION_JSON_VALUE)
  public SeasonDisplayListResponse.Season updateDisplayStart(
      @PathVariable long animeId,
      @PathVariable int seasonNumber,
      @RequestBody SeasonDisplayStartRequest request) {
    return toSeason(
        seasonDisplayService.updateDisplayStart(
            new UpdateSeasonDisplayStartCommand(
                animeId, seasonNumber, request.displayStartNumber())));
  }

  private static SeasonDisplayListResponse.Season toSeason(SeasonDisplayListResult.Season season) {
    return new SeasonDisplayListResponse.Season(
        season.seasonNumber(),
        season.displayStartNumber(),
        season.episodes().stream()
            .map(
                episode ->
                    new SeasonDisplayListResponse.Episode(
                        episode.absoluteNumber(),
                        episode.episodeNumber(),
                        episode.displayEpisodeNumber()))
            .toList());
  }
}
