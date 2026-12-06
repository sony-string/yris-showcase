package com.yris.admin.anime.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.DeleteAnimeCommand;
import com.yris.admin.anime.dto.interdomain.command.SaveAnimeTitlesCommand;
import com.yris.admin.anime.dto.interdomain.query.AnimeManageListQuery;
import com.yris.admin.anime.dto.interdomain.result.AnimeHeaderResult;
import com.yris.admin.anime.dto.interdomain.result.AnimeManagePageResult;
import com.yris.admin.anime.dto.interdomain.result.AnimePresentationResult;
import com.yris.admin.anime.dto.interdomain.result.AnimeRegistrationResult;
import com.yris.admin.anime.dto.interdomain.result.CoverUploadResult;
import com.yris.admin.anime.dto.interdomain.result.TmdbPostersResult;
import com.yris.admin.anime.exception.AnimeException;
import com.yris.admin.anime.service.AnimeCoverService;
import com.yris.admin.anime.service.AnimeHeaderService;
import com.yris.admin.anime.service.AnimeManageListService;
import com.yris.admin.anime.service.AnimePresentationService;
import com.yris.admin.anime.service.AnimeService;
import com.yris.admin.common.exception.CoverImageException;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 작품 쓰기 3종과 헤더 조회의 HTTP 경계 — <strong>계약이 응답에 그대로 나가는가</strong>.
 *
 * <p>service를 목으로 세운다. 여기서 보는 것은 판정이 아니라 그 판정이 나른 슬러그·상태코드·확장 필드가 <strong>ProblemDetail에 실려
 * 나가는가</strong>이기 때문이다. 판정 자체는 {@code AnimeRegistrationValidatorTest}와 통합 테스트가 본다.
 *
 * <p>헤더 조회에서는 응답 <strong>키 집합</strong>도 함께 본다. 계약이 정한 것은 값뿐 아니라 «무엇이 실리지 않는가»이고, 느슨한 비교는 응답이 넓어져도
 * 초록이라 그 절반을 검사하지 못한다.
 */
@WebMvcTest(AnimeController.class)
@Import(AdminSessionTestSupport.class)
class AnimeControllerTest {

  private static final String VALID_BODY =
      """
      {
        "wikiEntrypoint": "onepiece.fandom.com",
        "anilistMediaIds": [{"season": 1, "mediaId": 21}],
        "tmdbSeriesId": 37854,
        "blockSelection": ["episode-summary"],
        "musicSource": "wiki_catalog",
        "sourceToggles": {"subs": true, "anilistImage": false}
      }
      """;

  @Autowired private MockMvcTester mvc;

  @MockitoBean private AnimeService animeService;

  @MockitoBean private AnimeCoverService animeCoverService;

  @MockitoBean private AnimeHeaderService animeHeaderService;

  @MockitoBean private AnimeManageListService animeManageListService;

  @MockitoBean private AnimePresentationService animePresentationService;

  @Nested
  @DisplayName("작품 관리 목록")
  class Registrations {

    @Test
    @DisplayName("파라미터를 문자열 그대로 넘기고, 마지막 묶음의 nextCursor는 null로 실린다")
    void passesParametersAndCarriesNullCursor() {
      given(animeManageListService.page(new AnimeManageListQuery("12", "2", "프리렌")))
          .willReturn(
              new AnimeManagePageResult(
                  List.of(
                      new AnimeManagePageResult.Item(
                          11, "11", List.of("registration_missing"), false)),
                  null));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/registrations?cursor=12&size=2&query=프리렌")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"items": [{"animeId": 11, "displayTitle": "11",
                          "incompleteReasons": ["registration_missing"], "withdrawn": false}],
               "nextCursor": null}
              """);
    }

    @Test
    @DisplayName("파라미터 위반은 400 invalid-query")
    void reportsInvalidQuery() {
      given(animeManageListService.page(any()))
          .willThrow(AnimeException.invalidQuery("cursor must be a positive integer"));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/registrations?cursor=abc")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }
  }

  @Nested
  @DisplayName("등록")
  class Register {

    @Test
    @DisplayName("성공하면 200 { animeId, registrationPersisted: true }")
    void returnsIssuedIdentifier() {
      given(animeService.register(any())).willReturn(new AnimeRegistrationResult(7L, true));

      assertThat(post())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"animeId\": 7, \"registrationPersisted\": true}");
    }

    /**
     * 계약 호출이 장애로 실패한 결과가 <strong>실패 응답이 아니라 200 안의 플래그</strong>로 나간다.
     *
     * <p>최소 레코드는 이미 커밋돼 있어 되돌릴 것이 없다 — 실패로 내리면 화면이 «아무 일도 없었다»로 오해한다(ARCH §6 D-2).
     */
    @Test
    @DisplayName("등록 설정이 실리지 않아도 200이고 플래그로 드러난다")
    void surfacesPartialFailureAsFlag() {
      given(animeService.register(any())).willReturn(new AnimeRegistrationResult(7L, false));

      assertThat(post())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"animeId\": 7, \"registrationPersisted\": false}");
    }

    @Test
    @DisplayName("등록자 이름은 본문이 아니라 세션에서 온다")
    void takesActorNameFromSession() {
      given(animeService.register(any())).willReturn(new AnimeRegistrationResult(7L, true));

      assertThat(post()).hasStatusOk();

      ArgumentCaptor<AnimeRegistrationCommand> command =
          ArgumentCaptor.forClass(AnimeRegistrationCommand.class);
      then(animeService).should().register(command.capture());
      assertThat(command.getValue().actorName()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    @DisplayName("본문의 항목이 커맨드로 그대로 옮겨진다")
    void mapsRequestToCommand() {
      given(animeService.register(any())).willReturn(new AnimeRegistrationResult(7L, true));

      assertThat(post()).hasStatusOk();

      ArgumentCaptor<AnimeRegistrationCommand> captor =
          ArgumentCaptor.forClass(AnimeRegistrationCommand.class);
      then(animeService).should().register(captor.capture());
      AnimeRegistrationCommand command = captor.getValue();
      assertThat(command.wikiEntrypoint()).isEqualTo("onepiece.fandom.com");
      assertThat(command.anilistMediaIds())
          .singleElement()
          .satisfies(
              entry -> {
                assertThat(entry.season()).isEqualTo(1);
                assertThat(entry.mediaId()).isEqualTo(21);
              });
      assertThat(command.tmdbSeriesId()).isEqualTo(37_854L);
      assertThat(command.blockSelection()).containsExactly("episode-summary");
      assertThat(command.musicSource()).isEqualTo("wiki_catalog");
      assertThat(command.sourceToggles().subs()).isTrue();
      assertThat(command.sourceToggles().anilistImage()).isFalse();
    }

    /** 선검증 실패의 슬러그가 계약대로 나가는지 — {@code @Valid}에 맡기면 {@code invalid-request}로 덮여 여기서 깨진다. */
    @Test
    @DisplayName("선검증 실패는 카탈로그 슬러그와 어긋난 항목 이름을 낸다")
    void carriesValidationSlugAndField() {
      willThrow(AnimeException.missingRequiredField("tmdbSeriesId"))
          .given(animeService)
          .register(any());

      assertThat(post())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"type\": \"missing-required-field\", \"detail\": \"tmdbSeriesId\"}");
    }

    @Test
    @DisplayName("중복은 409 external-id-conflict — 겹친 식별자와 그 작품을 detail에 담는다")
    void reportsExternalIdConflict() {
      willThrow(AnimeException.externalIdConflict("anilist mediaId 21 is already used by anime 3"))
          .given(animeService)
          .register(any());

      assertThat(post())
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "external-id-conflict",
               "detail": "anilist mediaId 21 is already used by anime 3"}
              """);
    }

    /**
     * 확장 필드 {@code animeId}가 이 실패의 회수 수단이다.
     *
     * <p>최소 레코드는 남아 있고 되돌리지 않으므로, 그 식별자가 응답에 없으면 화면은 «무엇을 지워야 하는지» 모른 채 끝난다.
     */
    @Test
    @DisplayName("계약 검증 거부는 500 + 확장 필드 animeId")
    void carriesAnimeIdOnContractRejection() {
      willThrow(AnimeException.registrationContractRejected(7L, "block vocabulary violated"))
          .given(animeService)
          .register(any());

      assertThat(post())
          .hasStatus(HttpStatus.INTERNAL_SERVER_ERROR)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"registration-contract-rejected\", \"animeId\": 7}");
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult post() {
      return mvc.post()
          .uri("/v1/anime")
          .session(authenticatedSession())
          .contentType(MediaType.APPLICATION_JSON)
          .content(VALID_BODY)
          .exchange();
    }
  }

  @Nested
  @DisplayName("설정 갱신")
  class UpdateRegistration {

    @Test
    @DisplayName("성공하면 200 { animeId, registrationPersisted: true }")
    void returnsPersistedFlag() {
      given(animeService.updateRegistration(anyLong(), any()))
          .willReturn(new AnimeRegistrationResult(7L, true));

      assertThat(put())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"animeId\": 7, \"registrationPersisted\": true}");
    }

    @Test
    @DisplayName("없는 작품이면 404 anime-not-found")
    void reportsMissingAnime() {
      willThrow(AnimeException.animeNotFound(7L))
          .given(animeService)
          .updateRegistration(anyLong(), any());

      assertThat(put())
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"anime-not-found\"}");
    }

    /** 갱신은 core를 건드리지 않아 부분 성공이 없다 — 장애가 플래그가 아니라 502로 나가는 이유다. */
    @Test
    @DisplayName("계약 장애는 502 registration-contract-unavailable")
    void reportsContractOutage() {
      willThrow(AnimeException.registrationContractUnavailable("connection refused"))
          .given(animeService)
          .updateRegistration(anyLong(), any());

      assertThat(put())
          .hasStatus(HttpStatus.BAD_GATEWAY)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"registration-contract-unavailable\"}");
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult put() {
      return mvc.put()
          .uri("/v1/anime/7/registration")
          .session(authenticatedSession())
          .contentType(MediaType.APPLICATION_JSON)
          .content(VALID_BODY)
          .exchange();
    }
  }

  @Nested
  @DisplayName("삭제")
  class Delete {

    @Test
    @DisplayName("성공하면 200 · 빈 바디 · 행위자 이름은 세션에서 온다")
    void deletesWithSessionActor() {
      assertThat(mvc.delete().uri("/v1/anime/7").session(authenticatedSession()).exchange())
          .hasStatusOk();

      then(animeService).should().delete(new DeleteAnimeCommand(7L, ACCOUNT_ID));
    }

    @Test
    @DisplayName("잡 이력이 있으면 409 anime-delete-blocked")
    void reportsDeleteBlocked() {
      willThrow(AnimeException.animeDeleteBlocked("anime 7 has guide generation job history"))
          .given(animeService)
          .delete(any());

      assertThat(mvc.delete().uri("/v1/anime/7").session(authenticatedSession()).exchange())
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"anime-delete-blocked\"}");
    }
  }

  @Nested
  @DisplayName("커버 업로드")
  class UploadCover {

    private static final byte[] PNG = {
      (byte) 0x89, 'P', 'N', 'G', (byte) 0x0D, (byte) 0x0A, (byte) 0x1A, (byte) 0x0A
    };

    @Test
    @DisplayName("성공하면 200 { animeId, coverAssetUrl } — 저장은 키, 응답은 완성 URL")
    void returnsAbsoluteUrl() {
      given(animeCoverService.upload(any()))
          .willReturn(new CoverUploadResult(7L, "https://cdn.example/cover/7/cover.abc123.img"));

      assertThat(upload(PNG))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"animeId\": 7, \"coverAssetUrl\": \"https://cdn.example/cover/7/cover.abc123.img\"}");
    }

    /**
     * 파일 파트가 없어도 계약 슬러그가 나가는가.
     *
     * <p>{@code required = true}로 두면 부재를 Spring이 멀티파트 예외로 처리하고 {@code GlobalExceptionHandler}가
     * {@code type}을 {@code invalid-request}로 덮는다 — 이 테스트가 그 회귀를 잡는다.
     */
    @Test
    @DisplayName("파일 파트가 없으면 missing-required-field")
    void reportsMissingFilePart() {
      willThrow(AnimeException.missingRequiredField("file")).given(animeCoverService).upload(any());

      assertThat(
              mvc.perform(
                  MockMvcRequestBuilders.multipart("/v1/anime/7/cover")
                      .session(authenticatedSession())))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"missing-required-field\", \"detail\": \"file\"}");
    }

    @Test
    @DisplayName("못 쓰는 파일은 400 invalid-cover-file")
    void reportsInvalidCoverFile() {
      willThrow(CoverImageException.invalidFile("not an image"))
          .given(animeCoverService)
          .upload(any());

      assertThat(upload(PNG))
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"invalid-cover-file\"}");
    }

    /** 저장소 장애는 다른 저장을 되돌리지 않는다 — 커버가 별도 엔드포인트인 이유가 그것이다(PRD NFR-2). */
    @Test
    @DisplayName("저장소 장애는 502 cover-upload-failed")
    void reportsStoreOutage() {
      willThrow(AnimeException.coverUploadFailed("s3 down")).given(animeCoverService).upload(any());

      assertThat(upload(PNG))
          .hasStatus(HttpStatus.BAD_GATEWAY)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"cover-upload-failed\"}");
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult upload(byte[] bytes) {
      return mvc.perform(
          MockMvcRequestBuilders.multipart("/v1/anime/7/cover")
              .file(new MockMultipartFile("file", "cover.png", MediaType.IMAGE_PNG_VALUE, bytes))
              .session(authenticatedSession()));
    }
  }

  @Nested
  @DisplayName("TMDB 포스터 목록")
  class TmdbPosters {

    @Test
    @DisplayName("200 { posters: [...] } — service가 정한 순서 그대로")
    void returnsPosters() {
      given(animeCoverService.tmdbPosters(7L))
          .willReturn(
              new TmdbPostersResult(
                  List.of(
                      new TmdbPostersResult.Poster(
                          "/c.jpg",
                          2000,
                          3000,
                          "https://image.tmdb.org/t/p/original/c.jpg",
                          "https://image.tmdb.org/t/p/w342/c.jpg"))));

      assertThat(get())
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"posters":[{"filePath":"/c.jpg","width":2000,"height":3000,
                "imageUrl":"https://image.tmdb.org/t/p/original/c.jpg",
                "thumbnailUrl":"https://image.tmdb.org/t/p/w342/c.jpg"}]}
              """);
    }

    @Test
    @DisplayName("TMDB 실패는 502 tmdb-unavailable")
    void reportsTmdbOutage() {
      willThrow(AnimeException.tmdbUnavailable("tmdb down"))
          .given(animeCoverService)
          .tmdbPosters(7L);

      assertThat(get())
          .hasStatus(HttpStatus.BAD_GATEWAY)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"tmdb-unavailable\"}");
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult get() {
      return mvc.perform(
          MockMvcRequestBuilders.get("/v1/anime/7/tmdb-posters").session(authenticatedSession()));
    }
  }

  /**
   * 헤더 조회 — <strong>응답에 무엇이 실리고 무엇이 실리지 않는가</strong>.
   *
   * <p>값을 만드는 일은 계약 뷰가 하므로 여기서는 목을 세운다. 이 자리가 지는 것은 둘이다: 응답의 <strong>키 집합</strong>이 계약 그대로인가, 그리고
   * 경로 변수 위반이 카탈로그 슬러그를 단 {@code 400}으로 끝나는가. 실제 행 위의 값은 {@code AnimeHeaderQueryIT}가 본다.
   */
  @Nested
  @DisplayName("헤더 조회")
  class Header {

    private static final long ANIME_ID = 21L;

    @Test
    @DisplayName("성공하면 200 · 한국어 제목이 그대로 실린다")
    void returnsKoreanTitle() {
      given(animeHeaderService.header(ANIME_ID)).willReturn(fullTitles());

      assertThat(get(ANIME_ID))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.titleKo")
          .isEqualTo("원피스");
    }

    /**
     * 응답 키 집합을 <strong>엄격 비교</strong>로 고정한다.
     *
     * <p>느슨한 비교는 키가 늘어도 초록이다 — 그러면 «무엇을 싣지 않는다»는 계약의 절반이 아무 테스트도 지키지 않는 상태가 된다.
     */
    @Test
    @DisplayName("응답 키가 정확히 계약의 5개다")
    void carriesExactlyTheContractKeys() {
      given(animeHeaderService.header(ANIME_ID)).willReturn(fullTitles());

      assertThat(get(ANIME_ID))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"animeId": 21, "titleKo": "원피스", "titleNative": "ワンピース",
               "titleRomaji": "ONE PIECE", "titleEnglish": "One Piece"}
              """);
    }

    /** 대표 행에서 회차 축은 정의상 비어 있다 — 실어 봐야 언제나 {@code null}이고 소유는 FDH-139다. */
    @Test
    @DisplayName("회차 축 키가 응답에 없다")
    void hidesTheEpisodeAxis() {
      given(animeHeaderService.header(ANIME_ID)).willReturn(fullTitles());

      assertThat(get(ANIME_ID))
          .hasStatusOk()
          .bodyJson()
          .doesNotHavePath("$.episodeOrdinal")
          .doesNotHavePath("$.episodeTitleKo")
          .doesNotHavePath("$.episodeTitleEn");
    }

    /**
     * 미확보 여부·유래·해소 기록은 계약 밖이다.
     *
     * <p>앞의 둘은 이미 답이 나와 있고(전자는 {@code titleKo}가 {@code null}인 것과 같은 말, 후자는 검수 화면 몫), 해소 기록은 읽는 화면이
     * 아직 없다. 셋 다 가산이 비파괴적이라 수요가 생길 때 더한다.
     */
    @Test
    @DisplayName("미확보 여부·유래·해소 기록 키가 응답에 없다")
    void hidesDerivedAndDiagnosticValues() {
      given(animeHeaderService.header(ANIME_ID)).willReturn(fullTitles());

      assertThat(get(ANIME_ID))
          .hasStatusOk()
          .bodyJson()
          .doesNotHavePath("$.titleKoMissing")
          .doesNotHavePath("$.titleKoProvenance")
          .doesNotHavePath("$.rosterResolution");
    }

    @Test
    @DisplayName("제목 4축이 각자 필드로 실린다")
    void carriesEveryTitleAxis() {
      given(animeHeaderService.header(ANIME_ID)).willReturn(fullTitles());

      assertThat(get(ANIME_ID))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"titleNative": "ワンピース", "titleRomaji": "ONE PIECE", "titleEnglish": "One Piece"}
              """);
    }

    /** 키를 생략하면 소비자 스키마가 «형식이 다른 응답»으로 읽고 조회 전체를 실패로 접는다. */
    @Test
    @DisplayName("한국어 제목이 없으면 키를 생략하지 않고 null을 싣는다")
    void keepsTheKeyWhenKoreanTitleIsMissing() {
      given(animeHeaderService.header(34L))
          .willReturn(new AnimeHeaderResult(34L, null, "ワンピース", "ONE PIECE", "One Piece"));

      assertThat(get(34L))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"animeId": 34, "titleKo": null, "titleNative": "ワンピース",
               "titleRomaji": "ONE PIECE", "titleEnglish": "One Piece"}
              """);
    }

    /** 폴백은 목록·검색이 쓰는 공용 산식의 몫이다 — 헤더가 그것을 쓰면 «한국어 제목이 확보됐다»는 신호가 거짓이 된다. */
    @Test
    @DisplayName("로마자·영문이 있어도 한국어 제목 자리를 대체하지 않는다")
    void neverFallsBackIntoTheKoreanTitle() {
      given(animeHeaderService.header(34L))
          .willReturn(new AnimeHeaderResult(34L, null, null, "ONE PIECE", "One Piece"));

      assertThat(get(34L))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"animeId": 34, "titleKo": null, "titleNative": null,
               "titleRomaji": "ONE PIECE", "titleEnglish": "One Piece"}
              """);
    }

    @Test
    @DisplayName("대표 행이 없으면 404 anime-not-found")
    void reportsMissingRepresentativeRow() {
      willThrow(AnimeException.animeNotFound(999L)).given(animeHeaderService).header(999L);

      assertThat(get(999L))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("anime-not-found");
    }

    /**
     * 검증이 조회보다 앞선다 — 통과하면 못 쓰는 식별자로 남의 논리 DB를 한 번 두드리게 된다.
     *
     * <p>{@code detail}이 <strong>어긋난 파라미터와 사유</strong>를 적는지도 함께 본다. 프레임워크 기본 문구는 «Validation
     * failure» 하나여서 무엇이 어긋났는지가 응답에 없고, 그러면 요청을 고치려는 사람이 서버 로그를 봐야 한다.
     */
    @Test
    @DisplayName("0·음수는 조회 없이 400 invalid-request — detail이 어긋난 파라미터를 적는다")
    void rejectsNonPositiveIdentifier() {
      for (String identifier : List.of("0", "-1")) {
        assertThat(getRaw(identifier))
            .as("/v1/anime/%s", identifier)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .isLenientlyEqualTo(
                """
                {"type": "invalid-request", "detail": "animeId must be a positive integer"}
                """);
      }

      then(animeHeaderService).shouldHaveNoInteractions();
    }

    /**
     * 바인딩 단계에서 걸리는 위반도 카탈로그 슬러그를 단다.
     *
     * <p>덮지 않으면 {@code type}이 {@code about:blank}로 나가 클라이언트가 카탈로그에 없는 값을 만난다. 클래스에
     * {@code @Validated}를 붙이면 이 경로가 아예 {@code 500}으로 바뀌므로, 이 단언이 그 회귀도 함께 잡는다.
     */
    @Test
    @DisplayName("비정수·long 범위 초과도 500이 아니라 400이고 type이 about:blank가 아니다")
    void rejectsIdentifiersThatCannotBind() {
      for (String identifier : List.of("abc", "99999999999999999999")) {
        assertThat(getRaw(identifier))
            .as("/v1/anime/%s", identifier)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
        assertThat(getRaw(identifier))
            .as("/v1/anime/%s 의 detail", identifier)
            .bodyJson()
            .extractingPath("$.detail")
            .asString()
            .contains("animeId", identifier);
      }

      then(animeHeaderService).shouldHaveNoInteractions();
    }

    /**
     * 실패 응답의 형식은 RFC 9457 하나다 — {@code type}만 카탈로그 슬러그 문자열로 이탈한다.
     *
     * <p>404와 400을 <strong>함께</strong> 본다. 두 본문을 만드는 자리가 다르기 때문이다 — 404는 도메인 예외를 받는 어드바이스가, 400은
     * 프레임워크가 만든 것을 그 어드바이스가 덮어쓴 결과다. 400 쪽은 «슬러그가 맞나»만 보던 자리라 봉투(제목·상태)가 온전한지는 아무도 지키지 않았다. 슬러그 두
     * 종을 갈라 보는 이유도 같다: {@code 0}은 제약 검증, {@code abc}는 바인딩 실패로 경로가 다르다.
     */
    @Test
    @DisplayName("오류 본문이 ProblemDetail 형태다 — 404·400 양쪽")
    void carriesProblemDetailShape() {
      willThrow(AnimeException.animeNotFound(999L)).given(animeHeaderService).header(999L);

      assertThat(get(999L))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .hasPath("$.type")
          .hasPath("$.title")
          .hasPath("$.status")
          .hasPath("$.detail")
          .extractingPath("$.status")
          .isEqualTo(404);

      for (String identifier : List.of("0", "abc")) {
        assertThat(getRaw(identifier))
            .as("/v1/anime/%s", identifier)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .hasPath("$.type")
            .hasPath("$.title")
            .hasPath("$.status")
            .hasPath("$.detail")
            .extractingPath("$.status")
            .isEqualTo(400);
      }
    }

    private static AnimeHeaderResult fullTitles() {
      return new AnimeHeaderResult(ANIME_ID, "원피스", "ワンピース", "ONE PIECE", "One Piece");
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult get(long animeId) {
      return getRaw(String.valueOf(animeId));
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult getRaw(String identifier) {
      return mvc.get().uri("/v1/anime/" + identifier).session(authenticatedSession()).exchange();
    }
  }

  @Nested
  @DisplayName("표시 정보·제목 저장")
  class Presentation {

    @Test
    @DisplayName("표시 정보가 계약 필드 이름으로 나간다 — 빈 값은 null이다")
    void serializesPresentation() {
      given(animePresentationService.presentation(42L))
          .willReturn(
              new AnimePresentationResult(
                  42L, "진격의 거인", "Attack on Titan", "Shingeki no Kyojin", true, null));

      assertThat(
              mvc.get().uri("/v1/anime/42/presentation").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"animeId": 42, "titleKo": "진격의 거인", "titleEn": "Attack on Titan",
               "collectedTitleEn": "Shingeki no Kyojin", "titleEnDiverged": true,
               "coverAssetUrl": null}
              """);
    }

    /** 수행자 이름은 세션에서만 온다 — 본문으로 받으면 남의 이름으로 교정 감사를 남길 수 있다. */
    @Test
    @DisplayName("제목 저장은 본문 두 언어와 세션의 수행자 이름을 service에 넘긴다")
    void passesTitlesWithSessionActor() {
      given(animePresentationService.saveTitles(any()))
          .willReturn(new AnimePresentationResult(42L, "진격의 거인", null, null, false, null));

      assertThat(
              mvc.put()
                  .uri("/v1/anime/42/presentation/titles")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"titleKo\": \"진격의 거인\", \"titleEn\": null}")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.titleKo")
          .isEqualTo("진격의 거인");

      ArgumentCaptor<SaveAnimeTitlesCommand> command =
          ArgumentCaptor.forClass(SaveAnimeTitlesCommand.class);
      then(animePresentationService).should().saveTitles(command.capture());
      assertThat(command.getValue().animeId()).isEqualTo(42L);
      assertThat(command.getValue().titleKo()).isEqualTo("진격의 거인");
      assertThat(command.getValue().titleEn()).isNull();
      assertThat(command.getValue().actorName()).isNotBlank();
    }

    @Test
    @DisplayName("둘 다 비면 400 missing-required-field가 그대로 나간다")
    void missingTitlesCarryTheSlug() {
      given(animePresentationService.saveTitles(any()))
          .willThrow(AnimeException.missingRequiredField("titleKo,titleEn"));

      assertThat(
              mvc.put()
                  .uri("/v1/anime/42/presentation/titles")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{}")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("missing-required-field");
    }
  }
}
