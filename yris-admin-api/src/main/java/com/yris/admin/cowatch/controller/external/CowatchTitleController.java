package com.yris.admin.cowatch.controller.external;

import com.yris.admin.common.dto.PageResponse;
import com.yris.admin.common.security.AuthenticatedAdmin;
import com.yris.admin.cowatch.dto.api.external.request.AutoRefreshRequest;
import com.yris.admin.cowatch.dto.api.external.request.CowatchTitleCreateRequest;
import com.yris.admin.cowatch.dto.api.external.request.EpisodeAddRequest;
import com.yris.admin.cowatch.dto.api.external.request.EpisodeLinksRequest;
import com.yris.admin.cowatch.dto.api.external.request.EpisodeNumberRequest;
import com.yris.admin.cowatch.dto.api.external.request.PublicationRequest;
import com.yris.admin.cowatch.dto.api.external.request.RuntimeUpdateRequest;
import com.yris.admin.cowatch.dto.api.external.response.CowatchTitleListItemResponse;
import com.yris.admin.cowatch.dto.api.external.response.CowatchTitleResponse;
import com.yris.admin.cowatch.dto.api.external.response.CowatchTitleWriteResponse;
import com.yris.admin.cowatch.dto.api.external.response.EpisodeAddResponse;
import com.yris.admin.cowatch.dto.api.external.response.EpisodeLinkSuggestionsResponse;
import com.yris.admin.cowatch.dto.api.external.response.PublicationResponse;
import com.yris.admin.cowatch.dto.interdomain.command.AddEpisodeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeAutoRefreshCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangeEpisodeNumberCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ChangePublicationCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearCoupangPlayLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearNetflixLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.ClearTvingLinkCommand;
import com.yris.admin.cowatch.dto.interdomain.command.CreateCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchBannerCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchCoverCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteEpisodeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachCoupangPlayTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachNetflixTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DetachTvingTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.SaveEpisodeLinksCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UpdateRuntimeCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UploadCowatchBannerCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UploadCowatchCoverCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchTitlePageQuery;
import com.yris.admin.cowatch.dto.interdomain.query.EpisodeLinkSuggestionQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.dto.interdomain.result.EpisodeAddResult;
import com.yris.admin.cowatch.dto.interdomain.result.EpisodeLinkSuggestionsResult;
import com.yris.admin.cowatch.dto.interdomain.result.PublicationResult;
import com.yris.admin.cowatch.service.CowatchCollectService;
import com.yris.admin.cowatch.service.CowatchCoupangPlayService;
import com.yris.admin.cowatch.service.CowatchTitleService;
import com.yris.admin.cowatch.service.CowatchTvingService;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 같이보기 작품 관리 표면 — 목록·조회·추가·러닝타임·번호 고치기·회차 직접 추가·지우기·링크 떼기·넷플릭스 작품 떼기·우리 회차 연결·포스터(목록용
 * 커버·배너)·공개·삭제(ARCH §5.1).
 *
 * <p>경로 ID는 {@code @Positive long}이다 — 양의 정수가 아닌 경로는 400 {@code invalid-request}다. 쿼리는 문자열로 받아
 * service가 검증한다 ({@code invalid-query}). 수행자는 본문이 아니라 세션에서 온다.
 */
@RestController
@RequestMapping("/v1/cowatch-titles")
public class CowatchTitleController {

  private final CowatchTitleService cowatchTitleService;
  private final CowatchCollectService cowatchCollectService;
  private final CowatchTvingService cowatchTvingService;
  private final CowatchCoupangPlayService cowatchCoupangPlayService;

  public CowatchTitleController(
      CowatchTitleService cowatchTitleService,
      CowatchCollectService cowatchCollectService,
      CowatchTvingService cowatchTvingService,
      CowatchCoupangPlayService cowatchCoupangPlayService) {
    this.cowatchTitleService = cowatchTitleService;
    this.cowatchCollectService = cowatchCollectService;
    this.cowatchTvingService = cowatchTvingService;
    this.cowatchCoupangPlayService = cowatchCoupangPlayService;
  }

  /** #1 목록 — 최근 추가 순. */
  @GetMapping
  public PageResponse<CowatchTitleListItemResponse> list(
      @RequestParam(name = "query", required = false) String query,
      @RequestParam(name = "status", required = false) String status,
      @RequestParam(name = "autoRefresh", required = false) String autoRefresh,
      @RequestParam(name = "page", required = false) String page,
      @RequestParam(name = "size", required = false) String size) {
    CowatchTitlePageResult result =
        cowatchTitleService.list(new CowatchTitlePageQuery(query, status, autoRefresh, page, size));
    return new PageResponse<>(
        result.items().stream().map(CowatchResponses::listItem).toList(),
        result.page(),
        result.size(),
        result.totalCount());
  }

  /** #2 작품 조회. */
  @GetMapping("/{cowatchTitleId}")
  public CowatchTitleResponse detail(@PathVariable @Positive long cowatchTitleId) {
    return CowatchResponses.title(cowatchTitleService.detail(cowatchTitleId));
  }

  /** #5 작품 추가 — {@code result.cowatchTitleId}가 새 작품 ID. */
  @PostMapping
  public CowatchTitleWriteResponse create(
      @RequestBody CowatchTitleCreateRequest request, @AuthenticatedAdmin String actorName) {
    return write(
        cowatchCollectService.create(
            new CreateCowatchTitleCommand(request.tmdbId(), request.kind(), actorName)));
  }

  /** #7 러닝타임 수정 — null이면 TMDB 값으로. */
  @PutMapping("/{cowatchTitleId}/episodes/{cowatchEpisodeId}/runtime")
  public CowatchTitleWriteResponse updateRuntime(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @RequestBody RuntimeUpdateRequest request,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.updateRuntime(
            new UpdateRuntimeCommand(
                cowatchTitleId, cowatchEpisodeId, request.runtimeSec(), actorName)));
  }

  /** #30 번호 고치기 — 둘 다 null이면 자동 번호로 되돌린다. */
  @PutMapping("/{cowatchTitleId}/episodes/{cowatchEpisodeId}/number")
  public CowatchTitleWriteResponse changeEpisodeNumber(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @RequestBody EpisodeNumberRequest request,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.changeEpisodeNumber(
            new ChangeEpisodeNumberCommand(
                cowatchTitleId,
                cowatchEpisodeId,
                request.seasonNumber(),
                request.episodeNumber(),
                actorName)));
  }

  /** #31 회차 직접 추가 — 응답에 새 회차 ID {@code cowatchEpisodeId}를 더한다. */
  @PostMapping("/{cowatchTitleId}/episodes")
  public EpisodeAddResponse addEpisode(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody EpisodeAddRequest request,
      @AuthenticatedAdmin String actorName) {
    EpisodeAddResult result =
        cowatchTitleService.addEpisode(
            new AddEpisodeCommand(
                cowatchTitleId,
                request.seasonNumber(),
                request.episodeNumber(),
                request.runtimeSec(),
                request.titleKo(),
                request.titleEn(),
                request.airDate(),
                actorName));
    return new EpisodeAddResponse(
        CowatchResponses.title(result.result()), result.cowatchEpisodeId());
  }

  /** #32 직접 추가한 회차 지우기 — TMDB 회차는 409. */
  @DeleteMapping("/{cowatchTitleId}/episodes/{cowatchEpisodeId}")
  public CowatchTitleWriteResponse deleteEpisode(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.deleteEpisode(
            new DeleteEpisodeCommand(cowatchTitleId, cowatchEpisodeId, actorName)));
  }

  /** #12 넷플릭스 작품 떼기 — 경로는 넷플릭스 작품 ID. */
  @DeleteMapping("/{cowatchTitleId}/netflix-titles/{netflixTitleId}")
  public CowatchTitleWriteResponse detach(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long netflixTitleId,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.detach(
            new DetachNetflixTitleCommand(cowatchTitleId, netflixTitleId, actorName)));
  }

  /** T8 TVING 작품 떼기 — 경로 코드가 {@code P}와 숫자 아홉 자리가 아니면 400(SPEC-FDH-409-admin §3.1). */
  @DeleteMapping("/{cowatchTitleId}/tving-titles/{tvingTitleId}")
  public CowatchTitleWriteResponse detachTving(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable String tvingTitleId,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTvingService.detach(
            new DetachTvingTitleCommand(cowatchTitleId, tvingTitleId, actorName)));
  }

  /** T7 TVING 링크 떼기. */
  @DeleteMapping("/{cowatchTitleId}/episodes/{cowatchEpisodeId}/tving-link")
  public CowatchTitleWriteResponse clearTvingLink(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTvingService.clearLink(
            new ClearTvingLinkCommand(cowatchTitleId, cowatchEpisodeId, actorName)));
  }

  /** 쿠팡플레이 작품 떼기 — 경로 UUID가 소문자 UUID가 아니면 400(cowatch-extension#66). */
  @DeleteMapping("/{cowatchTitleId}/coupang-play-titles/{coupangPlayTitleId}")
  public CowatchTitleWriteResponse detachCoupangPlay(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable String coupangPlayTitleId,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchCoupangPlayService.detach(
            new DetachCoupangPlayTitleCommand(cowatchTitleId, coupangPlayTitleId, actorName)));
  }

  /** 쿠팡플레이 링크 떼기. */
  @DeleteMapping("/{cowatchTitleId}/episodes/{cowatchEpisodeId}/coupang-play-link")
  public CowatchTitleWriteResponse clearCoupangPlayLink(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchCoupangPlayService.clearLink(
            new ClearCoupangPlayLinkCommand(cowatchTitleId, cowatchEpisodeId, actorName)));
  }

  /** #15 링크 떼기. */
  @DeleteMapping("/{cowatchTitleId}/episodes/{cowatchEpisodeId}/netflix-link")
  public CowatchTitleWriteResponse clearLink(
      @PathVariable @Positive long cowatchTitleId,
      @PathVariable @Positive long cowatchEpisodeId,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.clearLink(
            new ClearNetflixLinkCommand(cowatchTitleId, cowatchEpisodeId, actorName)));
  }

  /** #16 연결안. */
  @GetMapping("/{cowatchTitleId}/episode-link-suggestions")
  public EpisodeLinkSuggestionsResponse suggestions(
      @PathVariable @Positive long cowatchTitleId,
      @RequestParam(name = "animeId", required = false) String animeId) {
    EpisodeLinkSuggestionsResult result =
        cowatchTitleService.suggestions(new EpisodeLinkSuggestionQuery(cowatchTitleId, animeId));
    return new EpisodeLinkSuggestionsResponse(
        new EpisodeLinkSuggestionsResponse.Anime(
            result.anime().animeId(), result.anime().registrationTmdbId()),
        result.rows().stream()
            .map(
                row ->
                    new EpisodeLinkSuggestionsResponse.Row(
                        row.episodeId(),
                        row.absoluteNumber(),
                        row.seasonNumber(),
                        row.episodeNumber(),
                        row.suggestedCowatchEpisodeId(),
                        row.currentCowatchEpisodeId(),
                        row.usedByCowatchTitleId()))
            .toList());
  }

  /** #17 연결 저장 — 전체 교체. */
  @PutMapping("/{cowatchTitleId}/episode-links")
  public CowatchTitleWriteResponse saveEpisodeLinks(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody EpisodeLinksRequest request,
      @AuthenticatedAdmin String actorName) {
    List<SaveEpisodeLinksCommand.Link> links =
        request.links() == null
            ? null
            : request.links().stream()
                .map(
                    link ->
                        link == null
                            ? null
                            : new SaveEpisodeLinksCommand.Link(
                                link.cowatchEpisodeId(), link.episodeId()))
                .toList();
    return write(
        cowatchTitleService.saveEpisodeLinks(
            new SaveEpisodeLinksCommand(cowatchTitleId, request.animeId(), links, actorName)));
  }

  /**
   * #18 커버 올리기 — 파일 파트를 {@code required = false}로 받는다. 필수로 선언하면 부재가 Spring 예외로 {@code
   * invalid-request}가 되어 {@code missing-required-field}가 나가지 않는다(가이드 커버 선례).
   */
  @PostMapping(path = "/{cowatchTitleId}/cover", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public CowatchTitleWriteResponse uploadCover(
      @PathVariable @Positive long cowatchTitleId,
      @RequestPart(name = "file", required = false) MultipartFile file,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.uploadCover(
            new UploadCowatchCoverCommand(cowatchTitleId, bytesOf(file), actorName)));
  }

  /** #19 커버 지우기 — 키만 비운다. */
  @DeleteMapping("/{cowatchTitleId}/cover")
  public CowatchTitleWriteResponse deleteCover(
      @PathVariable @Positive long cowatchTitleId, @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.deleteCover(new DeleteCowatchCoverCommand(cowatchTitleId, actorName)));
  }

  /** #25 배너 올리기 — 커버 올리기(#18)와 같은 파트·검사·오류이고 배너 칸만 바꾼다. */
  @PostMapping(path = "/{cowatchTitleId}/banner", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public CowatchTitleWriteResponse uploadBanner(
      @PathVariable @Positive long cowatchTitleId,
      @RequestPart(name = "file", required = false) MultipartFile file,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.uploadBanner(
            new UploadCowatchBannerCommand(cowatchTitleId, bytesOf(file), actorName)));
  }

  /** #26 배너 지우기 — 배너 키만 비운다. */
  @DeleteMapping("/{cowatchTitleId}/banner")
  public CowatchTitleWriteResponse deleteBanner(
      @PathVariable @Positive long cowatchTitleId, @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.deleteBanner(
            new DeleteCowatchBannerCommand(cowatchTitleId, actorName)));
  }

  /** #20 공개 켜기·끄기. */
  @PutMapping("/{cowatchTitleId}/publication")
  public PublicationResponse changePublication(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody PublicationRequest request,
      @AuthenticatedAdmin String actorName) {
    PublicationResult result =
        cowatchTitleService.changePublication(
            new ChangePublicationCommand(cowatchTitleId, request.published(), actorName));
    return new PublicationResponse(
        CowatchResponses.title(result.result()),
        result.unselectableEpisodes().stream()
            .map(
                episode ->
                    new PublicationResponse.UnselectableEpisode(
                        episode.cowatchEpisodeId(),
                        episode.cumulativeNumber(),
                        episode.seasonNumber(),
                        episode.episodeNumber(),
                        episode.reason()))
            .toList());
  }

  /** #33 정기 갱신 켜기·끄기 — 같은 값이면 무변경·이력 없음. */
  @PutMapping("/{cowatchTitleId}/auto-refresh")
  public CowatchTitleWriteResponse changeAutoRefresh(
      @PathVariable @Positive long cowatchTitleId,
      @RequestBody AutoRefreshRequest request,
      @AuthenticatedAdmin String actorName) {
    return write(
        cowatchTitleService.changeAutoRefresh(
            new ChangeAutoRefreshCommand(cowatchTitleId, request.autoRefresh(), actorName)));
  }

  /** #21 삭제 — 비공개만. 빈 바디 200. */
  @DeleteMapping("/{cowatchTitleId}")
  public void delete(
      @PathVariable @Positive long cowatchTitleId, @AuthenticatedAdmin String actorName) {
    cowatchTitleService.delete(new DeleteCowatchTitleCommand(cowatchTitleId, actorName));
  }

  private static CowatchTitleWriteResponse write(CowatchTitleResult result) {
    return new CowatchTitleWriteResponse(CowatchResponses.title(result));
  }

  /** 파트가 없으면 null — «파일 없음» 판정은 service가 계약 슬러그로 낸다. */
  private static byte[] bytesOf(MultipartFile file) {
    if (file == null || file.isEmpty()) {
      return null;
    }
    try {
      return file.getBytes();
    } catch (IOException exception) {
      throw new UncheckedIOException("멀티파트 파일을 읽지 못했다", exception);
    }
  }
}
