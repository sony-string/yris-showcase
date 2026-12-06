package com.yris.admin.job.controller.external;

import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.job.dto.api.external.request.JobLaunchRequest;
import com.yris.admin.job.dto.api.external.response.RegisteredAnimeListResponse;
import com.yris.admin.job.dto.api.external.response.RegisteredAnimeListResponse.RegisteredAnime;
import com.yris.admin.job.dto.interdomain.command.LaunchJobCommand;
import com.yris.admin.job.dto.interdomain.result.RegisteredAnimeResult;
import com.yris.admin.job.service.AnimeJobService;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 등록 작품 목록 조회와 잡 발주의 HTTP 경계.
 *
 * <p>발주자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}) — 본문으로 받으면 누구든 남의 이름으로 잡을 태울 수
 * 있고, 그 이름이 파이프라인 잡 기록에 그대로 남는다. 세션이 없으면 인증 인터셉터가 401로 막으므로 여기에는 그 분기가 없다.
 *
 * <p>검증을 컨트롤러가 하지 않는다. 애노테이션 검증에 맡기면 프레임워크가 만든 4xx가 되어 오류 카탈로그의 슬러그({@code invalid-episode-range}
 * 등)가 응답에 나오지 않는다 — 화면은 슬러그로 문구를 고르므로 그 순간 사유 표시가 사라진다.
 */
@RestController
@RequestMapping("/v1/anime")
public class AnimeJobController {

  private final AnimeJobService animeJobService;

  public AnimeJobController(AnimeJobService animeJobService) {
    this.animeJobService = animeJobService;
  }

  /**
   * 등록 작품 목록 — 발주 폼의 재료 전부.
   *
   * <p>정렬은 서버가 확정한다(실행 가능 작품 먼저 → 표시명 → 식별자). 0건이면 빈 목록을 낸다 — 화면이 그것으로 시작 안내를 그린다.
   */
  @GetMapping("/registered")
  public RegisteredAnimeListResponse registered() {
    return new RegisteredAnimeListResponse(
        animeJobService.listRegistered().stream().map(AnimeJobController::toResponse).toList());
  }

  /**
   * 잡 발주 — 성공하면 <strong>빈 바디 200</strong>이다.
   *
   * <p>생성 성공에 식별자를 싣는 규약의 명시 예외다. 잡은 이 응답 뒤에 비동기로 만들어지므로 응답 시점에 식별자가 존재하지 않는다 — 화면은 그 작품 개요 탭으로 이동해
   * 실행 이력을 읽는다.
   *
   * <p>본문을 선택으로 받는다. 세 항목이 모두 선택이라 «아무것도 지정하지 않은 발주»가 정상 요청이고, 그때 본문을 아예 보내지 않는 클라이언트를 형식 오류로 막을
   * 이유가 없다.
   */
  @PostMapping(path = "/{animeId}/jobs", consumes = MediaType.APPLICATION_JSON_VALUE)
  public void launchJob(
      @PathVariable long animeId,
      @RequestBody(required = false) JobLaunchRequest request,
      @AuthenticatedAdmin String actorName) {
    animeJobService.launch(toCommand(animeId, request, actorName));
  }

  private static LaunchJobCommand toCommand(
      long animeId, JobLaunchRequest request, String actorName) {
    String jobType = request == null ? null : request.jobType();
    JobLaunchRequest.EpisodeRange episodeRange = request == null ? null : request.episodeRange();
    List<String> commandScope = request == null ? null : request.commandScope();
    return new LaunchJobCommand(
        animeId,
        jobType,
        episodeRange == null
            ? null
            : new LaunchJobCommand.EpisodeRangeInput(episodeRange.start(), episodeRange.end()),
        commandScope,
        actorName);
  }

  private static RegisteredAnime toResponse(RegisteredAnimeResult result) {
    return new RegisteredAnime(
        result.animeId(),
        result.displayTitle(),
        result.withdrawn(),
        result.incompleteReasons(),
        result.hasActiveJob(),
        result.progressedThrough(),
        result.requestedRange() == null
            ? null
            : new RegisteredAnimeListResponse.EpisodeRange(
                result.requestedRange().start(), result.requestedRange().end()));
  }
}
