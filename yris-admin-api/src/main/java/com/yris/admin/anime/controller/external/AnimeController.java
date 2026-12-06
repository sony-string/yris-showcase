package com.yris.admin.anime.controller.external;

import com.yris.admin.anime.dto.api.external.request.AnimeRegistrationRequest;
import com.yris.admin.anime.dto.api.external.request.SaveAnimeTitlesRequest;
import com.yris.admin.anime.dto.api.external.response.AnimeHeaderResponse;
import com.yris.admin.anime.dto.api.external.response.AnimeManagePageResponse;
import com.yris.admin.anime.dto.api.external.response.AnimePresentationResponse;
import com.yris.admin.anime.dto.api.external.response.AnimeRegistrationResponse;
import com.yris.admin.anime.dto.api.external.response.CoverUploadResponse;
import com.yris.admin.anime.dto.api.external.response.PlotBasisResponse;
import com.yris.admin.anime.dto.api.external.response.TmdbPostersResponse;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.DeleteAnimeCommand;
import com.yris.admin.anime.dto.interdomain.command.SaveAnimeTitlesCommand;
import com.yris.admin.anime.dto.interdomain.command.UploadCoverCommand;
import com.yris.admin.anime.dto.interdomain.query.AnimeManageListQuery;
import com.yris.admin.anime.dto.interdomain.result.AnimeHeaderResult;
import com.yris.admin.anime.dto.interdomain.result.AnimeManagePageResult;
import com.yris.admin.anime.dto.interdomain.result.AnimePresentationResult;
import com.yris.admin.anime.dto.interdomain.result.AnimeRegistrationResult;
import com.yris.admin.anime.dto.interdomain.result.CoverUploadResult;
import com.yris.admin.anime.dto.interdomain.result.PlotBasisResult;
import com.yris.admin.anime.dto.interdomain.result.TmdbPostersResult;
import com.yris.admin.anime.service.AnimeCoverService;
import com.yris.admin.anime.service.AnimeHeaderService;
import com.yris.admin.anime.service.AnimeManageListService;
import com.yris.admin.anime.service.AnimePresentationService;
import com.yris.admin.anime.service.AnimeService;
import com.yris.admin.common.security.AuthenticatedAdmin;
import jakarta.validation.constraints.Positive;
import java.io.IOException;
import java.io.UncheckedIOException;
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
 * 작품 등록·설정 갱신·삭제와 헤더 조회의 HTTP 경계.
 *
 * <p>등록자 이름은 <strong>세션에서만</strong> 온다({@code @AuthenticatedAdmin}) — 본문으로 받으면 누구든 남의 이름으로 감사를 남길 수
 * 있다(PRD NFR-3). 세션이 없으면 인증 인터셉터가 {@code 401}로 막으므로 이 컨트롤러에는 그 분기가 없다.
 *
 * <p>성공은 전부 {@code 200}이다 — 생성을 {@code 201}로 세분하지 않고 만들어진 식별자를 바디에 싣는다({@code backend/api.md}).
 *
 * <p><strong>클래스에 {@code @Validated}를 붙이지 않는다.</strong> 붙이는 순간 스프링 내장 메서드 검증이 꺼지고 대신 잡는 핸들러가 없는
 * {@code ConstraintViolationException}만 남아, 경로 변수 위반이 {@code 400}이 아니라 {@code 500}으로 나간다.
 */
@RestController
@RequestMapping("/v1/anime")
public class AnimeController {

  private final AnimeService animeService;
  private final AnimeCoverService animeCoverService;
  private final AnimeHeaderService animeHeaderService;
  private final AnimeManageListService animeManageListService;
  private final AnimePresentationService animePresentationService;

  public AnimeController(
      AnimeService animeService,
      AnimeCoverService animeCoverService,
      AnimeHeaderService animeHeaderService,
      AnimeManageListService animeManageListService,
      AnimePresentationService animePresentationService) {
    this.animeService = animeService;
    this.animeCoverService = animeCoverService;
    this.animeHeaderService = animeHeaderService;
    this.animeManageListService = animeManageListService;
    this.animePresentationService = animePresentationService;
  }

  /**
   * 편집 화면 표시 정보 — 운영 DB 제목 두 언어·커버와, 파이프라인이 수집한 영어 제목과의 갈림.
   *
   * <p>등록 설정 조회({@code …/registration})에 얹지 않는다 — 그 조회는 다른 스토리 소유이고(스토리 결정 SD-12), 표시 정보는 운영 DB에서
   * 읽는다.
   */
  @GetMapping("/{animeId}/presentation")
  public AnimePresentationResponse presentation(@PathVariable long animeId) {
    return toPresentationResponse(animePresentationService.presentation(animeId));
  }

  /**
   * 작품 제목 저장 — 한국어는 파이프라인(수기 표시)과 운영 DB 양쪽에, 영어는 운영 DB에만(스토리 결정 SD-17).
   *
   * <p>등록·등록 설정 요청과 따로 둔다 — 그 둘은 전체 덮어쓰기 본문이라 제목을 실으면 설정만 고친 저장도 제목 교정 계약을 부른다(ARCH §6 D-10). 수행자
   * 이름은 세션에서만 온다.
   */
  @PutMapping(path = "/{animeId}/presentation/titles", consumes = MediaType.APPLICATION_JSON_VALUE)
  public AnimePresentationResponse saveTitles(
      @PathVariable long animeId,
      @RequestBody SaveAnimeTitlesRequest request,
      @AuthenticatedAdmin String actorName) {
    return toPresentationResponse(
        animePresentationService.saveTitles(
            new SaveAnimeTitlesCommand(animeId, request.titleKo(), request.titleEn(), actorName)));
  }

  private static AnimePresentationResponse toPresentationResponse(AnimePresentationResult result) {
    return new AnimePresentationResponse(
        result.animeId(),
        result.titleKo(),
        result.titleEn(),
        result.collectedTitleEn(),
        result.titleEnDiverged(),
        result.coverAssetUrl());
  }

  /**
   * 작품 관리 목록 — 작품 식별자 내림차순 커서 페이징(SPEC-FDH-135-list-api).
   *
   * <p>파라미터를 문자열로 받는다. 숫자로 바인딩하면 변환 실패가 {@code invalid-request}로 나가 계약의 {@code invalid-query}가 나오지
   * 않는다 — 검증은 service가 한다.
   */
  @GetMapping("/registrations")
  public AnimeManagePageResponse registrations(
      @RequestParam(required = false) String cursor,
      @RequestParam(required = false) String size,
      @RequestParam(required = false) String query) {
    AnimeManagePageResult result =
        animeManageListService.page(new AnimeManageListQuery(cursor, size, query));
    return new AnimeManagePageResponse(
        result.items().stream()
            .map(
                item ->
                    new AnimeManagePageResponse.Item(
                        item.animeId(),
                        item.displayTitle(),
                        item.incompleteReasons(),
                        item.withdrawn()))
            .toList(),
        result.nextCursor());
  }

  /**
   * 작품 헤더 조회 — 워크스페이스 탭바가 읽는 제목 4축.
   *
   * <p>제목 축이 비어도 <strong>키를 생략하지 않고</strong> {@code null}을 싣는다. 어느 축도 다른 축으로 대체하지 않는다 — 폴백은 목록·검색이
   * 쓰는 어드민 공용 산식의 몫이고, 헤더는 «한국어 제목이 확보됐는가»를 그대로 보여야 한다.
   *
   * <p>리터럴 세그먼트를 삼키지 않는다. 같은 {@code GET}으로 매핑된 {@code /search}·{@code /registered}가 이미 서 있지만, 스프링의
   * 경로 패턴이 리터럴을 경로 변수보다 먼저 매칭하므로 여기에 방어 코드를 두지 않는다.
   *
   * <p>{@code @Positive}가 0·음수를 잡고, 비정수·{@code long} 범위 초과는 그보다 앞선 바인딩 단계에서 걸린다. 둘 다 조회에 닿지 않고
   * {@code 400 invalid-request}로 끝난다 — 후자의 {@code type}을 카탈로그 슬러그로 덮는 것은 {@code
   * GlobalExceptionHandler}다.
   */
  @GetMapping("/{animeId}")
  public AnimeHeaderResponse header(
      @PathVariable @Positive(message = "must be a positive integer") long animeId) {
    AnimeHeaderResult result = animeHeaderService.header(animeId);
    return new AnimeHeaderResponse(
        result.animeId(),
        result.titleKo(),
        result.titleNative(),
        result.titleRomaji(),
        result.titleEnglish());
  }

  /** 작품 등록. {@code registrationPersisted: false}면 최소 레코드만 생기고 등록 설정이 실리지 않은 상태다. */
  @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
  public AnimeRegistrationResponse register(
      @RequestBody AnimeRegistrationRequest request, @AuthenticatedAdmin String actorName) {
    AnimeRegistrationResult result = animeService.register(toCommand(request, actorName));
    return new AnimeRegistrationResponse(result.animeId(), result.registrationPersisted());
  }

  /**
   * 등록 설정 갱신 — <strong>전체 덮어쓰기</strong>다.
   *
   * <p>부분 갱신이 아니므로 안 보낸 항목은 계약 기본값으로 접힌다. 화면이 프리필 없이 저장하면 값이 사라지는 이유가 이것이고, 그래서 편집 화면은 아래 조회 엔드포인트로
   * 먼저 채운다.
   */
  @PutMapping(path = "/{animeId}/registration", consumes = MediaType.APPLICATION_JSON_VALUE)
  public AnimeRegistrationResponse updateRegistration(
      @PathVariable long animeId,
      @RequestBody AnimeRegistrationRequest request,
      @AuthenticatedAdmin String actorName) {
    AnimeRegistrationResult result =
        animeService.updateRegistration(animeId, toCommand(request, actorName));
    return new AnimeRegistrationResponse(result.animeId(), result.registrationPersisted());
  }

  /**
   * 회차별 줄거리 원천 — 회차 목록·개요 카드·잡 실행 카드가 함께 읽는다. 쓰지 않는다.
   *
   * <p>등록 설정이 없거나 철회된 작품은 자막 보충 꺼짐·빈 지정·빈 회차다. 작품이 없으면 {@code 404 anime-not-found}.
   */
  @GetMapping("/{animeId}/plot-basis")
  public PlotBasisResponse plotBasis(@PathVariable long animeId) {
    PlotBasisResult result = animeService.plotBasis(animeId);
    return new PlotBasisResponse(
        result.useSubtitle(),
        new PlotBasisResponse.SubtitleBasis(
            result.subtitleBasis().ordinals(), result.subtitleBasis().fromOrdinal()),
        result.episodes().stream()
            .map(
                episode ->
                    new PlotBasisResponse.Episode(
                        episode.episodeOrdinal(),
                        episode.state(),
                        episode.reason(),
                        episode.wikiEnglishChars()))
            .toList());
  }

  /**
   * 커버 업로드 — 저장은 키, 응답은 완성 URL.
   *
   * <p>파일 파트를 {@code required = false}로 받는 것은 <strong>슬러그를 지키기 위해서</strong>다. 필수로 선언하면 부재를 Spring이
   * 멀티파트 예외로 처리하고 {@code GlobalExceptionHandler}가 그 {@code type}을 {@code invalid-request}로 덮어, 계약이
   * 정한 {@code missing-required-field}가 응답에 나오지 않는다.
   *
   * <p>같은 작품에 다시 올리면 새 키가 만들어져 그 값으로 바뀐다 — 키가 콘텐츠 주소라 같은 바이트면 키도 같아 같은 자리를 덮고, 바이트가 다르면 옛 객체가 고아로
   * 남는다(지우지 않는다).
   */
  @PostMapping(path = "/{animeId}/cover", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  public CoverUploadResponse uploadCover(
      @PathVariable long animeId,
      @RequestPart(name = "file", required = false) MultipartFile file) {
    CoverUploadResult result =
        animeCoverService.upload(new UploadCoverCommand(animeId, bytesOf(file)));
    return new CoverUploadResponse(result.animeId(), result.coverAssetUrl());
  }

  /**
   * TMDB 포스터 목록 — 언어 표기 없는 시리즈 포스터, 대표 포스터가 첫 자리. 쓰지 않는다.
   *
   * <p>등록 설정이 없거나 철회된 작품은 빈 목록이다. TMDB 실패는 {@code 502 tmdb-unavailable}.
   */
  @GetMapping("/{animeId}/tmdb-posters")
  public TmdbPostersResponse tmdbPosters(@PathVariable long animeId) {
    TmdbPostersResult result = animeCoverService.tmdbPosters(animeId);
    return new TmdbPostersResponse(
        result.posters().stream()
            .map(
                poster ->
                    new TmdbPostersResponse.Poster(
                        poster.filePath(),
                        poster.width(),
                        poster.height(),
                        poster.imageUrl(),
                        poster.thumbnailUrl()))
            .toList());
  }

  /** 작품 삭제 — 잡 이력이 있으면 {@code 409}로 막는다. 응답 바디는 없다. */
  @DeleteMapping("/{animeId}")
  public void delete(@PathVariable long animeId, @AuthenticatedAdmin String actorName) {
    animeService.delete(new DeleteAnimeCommand(animeId, actorName));
  }

  /** 파트가 없으면 {@code null}을 넘긴다 — «파일 없음» 판정은 service가 계약 슬러그로 낸다. */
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

  private static AnimeRegistrationCommand toCommand(
      AnimeRegistrationRequest request, String actorName) {
    return new AnimeRegistrationCommand(
        request.wikiEntrypoint(),
        request.anilistMediaIds() == null
            ? null
            : request.anilistMediaIds().stream()
                .map(
                    entry ->
                        entry == null
                            ? null
                            : new AnimeRegistrationCommand.AnilistMediaId(
                                entry.season(), entry.mediaId()))
                .toList(),
        request.tmdbSeriesId(),
        request.blockSelection(),
        request.musicSource(),
        request.sourceToggles() == null
            ? null
            : new AnimeRegistrationCommand.SourceToggles(
                request.sourceToggles().subs(), request.sourceToggles().anilistImage()),
        request.useSubtitle(),
        request.subtitleBasis() == null
            ? null
            : new AnimeRegistrationCommand.SubtitleBasis(
                request.subtitleBasis().ordinals(), request.subtitleBasis().fromOrdinal()),
        actorName);
  }
}
