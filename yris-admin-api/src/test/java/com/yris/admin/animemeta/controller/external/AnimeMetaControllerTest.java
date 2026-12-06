package com.yris.admin.animemeta.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.ACCOUNT_ID;
import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.admin.animemeta.dto.interdomain.command.ConfirmSourceMappingCommand;
import com.yris.admin.animemeta.dto.interdomain.command.CorrectEpisodeTitleCommand;
import com.yris.admin.animemeta.dto.interdomain.result.AnimeMetaSummaryResult;
import com.yris.admin.animemeta.dto.interdomain.result.AnimeMetaTitleResult;
import com.yris.admin.animemeta.dto.interdomain.result.EpisodeApplyResult;
import com.yris.admin.animemeta.dto.interdomain.result.EpisodeMetaListResult;
import com.yris.admin.animemeta.dto.interdomain.result.SourceMappingListResult;
import com.yris.admin.animemeta.service.AnimeMetaService;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 회차 메타 탭의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가는가</strong>.
 *
 * <p>service를 목으로 세운다. 여기서 보는 것은 판정이 아니라 그 판정이 나른 값이 계약이 정한 이름·형태로 직렬화되는가이고, 판정 자체는 통합 테스트가 실제 계약 뷰
 * 위에서 본다.
 *
 * <p>원어 제목의 와이어 이름({@code native})은 자바 예약어라 필드 이름과 갈린다 — 그 어긋남이 실제 응답에서 메워지는지 확인할 수 있는 자리가 여기뿐이다.
 */
@WebMvcTest(AnimeMetaController.class)
@Import(AdminSessionTestSupport.class)
class AnimeMetaControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private AnimeMetaService animeMetaService;

  @Nested
  @DisplayName("요약 조회")
  class Summary {

    @Test
    @DisplayName("제목 4축과 잔량이 계약 필드 이름으로 실린다")
    void serializesTitlesAndPending() {
      given(animeMetaService.summary(21L))
          .willReturn(
              new AnimeMetaSummaryResult(
                  new AnimeMetaTitleResult("원피스", "collected"),
                  "ONE PIECE",
                  "ONE PIECE",
                  "ONE PIECE",
                  "One Piece",
                  true,
                  new AnimeMetaSummaryResult.Pending(3, 4, 2),
                  true));

      assertThat(mvc.get().uri("/v1/anime/21/metadata").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"titles": {"ko": {"value": "원피스", "provenance": "collected"},
                          "native": "ONE PIECE", "romaji": "ONE PIECE", "english": "ONE PIECE",
                          "englishServing": "One Piece", "englishDiverged": true},
               "pending": {"titleKoMissing": 3, "notApplied": 4, "sourceMappingUnresolved": 2},
               "applyAvailable": true}
              """);
    }

    /** 수집 전 작품도 정상 응답이다 — 4축이 비어 있는 것이 그 상태의 모습이고, 화면은 그 위에서 교정 입력을 연다. */
    @Test
    @DisplayName("계약 대표 행이 없으면 제목 4축이 null로 나간다")
    void serializesAbsentTitlesAsNull() {
      given(animeMetaService.summary(21L))
          .willReturn(
              new AnimeMetaSummaryResult(
                  new AnimeMetaTitleResult(null, null),
                  null,
                  null,
                  null,
                  null,
                  false,
                  new AnimeMetaSummaryResult.Pending(1, 0, 0),
                  false));

      assertThat(mvc.get().uri("/v1/anime/21/metadata").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"titles": {"ko": {"value": null, "provenance": null},
                          "native": null, "romaji": null, "english": null,
                          "englishServing": null, "englishDiverged": false},
               "applyAvailable": false}
              """);
    }
  }

  @Nested
  @DisplayName("회차 목록")
  class Episodes {

    @Test
    @DisplayName("두 축과 반영 상태가 각각 따로 실린다")
    void serializesBothAxes() {
      given(animeMetaService.episodes(21L))
          .willReturn(
              new EpisodeMetaListResult(
                  List.of(
                      new EpisodeMetaListResult.Episode(
                          3,
                          new AnimeMetaTitleResult("Morgania", "collected"),
                          new AnimeMetaTitleResult("역광의 해석", "manual"),
                          "Old English",
                          null,
                          "diverged")),
                  1,
                  1));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/21/metadata/episodes")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"episodeOrdinal": 3,
                          "collected": {"en": {"value": "Morgania", "provenance": "collected"},
                                        "ko": {"value": "역광의 해석", "provenance": "manual"}},
                          "serving": {"en": "Old English", "ko": null},
                          "applyState": "diverged"}],
               "totalCount": 1, "pendingCount": 1}
              """);
    }

    @Test
    @DisplayName("회차 축이 비면 200 빈 목록이다")
    void serializesEmptyList() {
      given(animeMetaService.episodes(21L)).willReturn(new EpisodeMetaListResult(List.of(), 0, 0));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/21/metadata/episodes")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"items\": [], \"totalCount\": 0, \"pendingCount\": 0}");
    }
  }

  @Nested
  @DisplayName("소스 매핑 목록")
  class SourceMappings {

    /** 실패 갈래 코드는 서버가 옮기지 않는다 — 사람 말로 옮기는 자리는 화면이고, 계약이 갈래를 늘려도 목록이 서야 한다. */
    @Test
    @DisplayName("marker가 원문 그대로 실리고 대기 표시가 함께 나간다")
    void serializesMarkerAsIs() {
      given(animeMetaService.sourceMappings(21L))
          .willReturn(
              new SourceMappingListResult(
                  List.of(
                      new SourceMappingListResult.SourceMapping(
                          "tmdb",
                          "s1e4",
                          "review_required",
                          null,
                          "tmdb_mapping_unresolved",
                          null,
                          "Luffy's Past!",
                          null,
                          "1999-11-17",
                          true,
                          4)),
                  1));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/21/metadata/source-mappings")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"source": "tmdb", "sourceKey": "s1e4",
                          "mappingState": "review_required", "episodeOrdinal": null,
                          "marker": "tmdb_mapping_unresolved", "correctionChannel": null,
                          "sourceTitleEn": "Luffy's Past!", "sourceTitleKo": null,
                          "sourceAirDate": "1999-11-17",
                          "commandPending": true, "pendingOrdinal": 4}],
               "totalCount": 1}
              """);
    }
  }

  @Nested
  @DisplayName("제목 교정")
  class Correction {

    /** 화면이 성공 시 조회 3종을 다시 읽으므로 응답에 실을 값이 없다. */
    @Test
    @DisplayName("성공은 200 빈 바디다")
    void answersWithEmptyBody() {
      assertThat(putEpisodeTitle("{\"field\": \"ko\", \"value\": \"역광의 해석\"}"))
          .hasStatusOk()
          .bodyText()
          .isEmpty();
    }

    @Test
    @DisplayName("본문 항목과 세션 이름이 커맨드로 옮겨진다")
    void mapsRequestAndSessionToCommand() {
      assertThat(putEpisodeTitle("{\"field\": \"ko\", \"value\": \"역광의 해석\"}")).hasStatusOk();

      ArgumentCaptor<CorrectEpisodeTitleCommand> captor =
          ArgumentCaptor.forClass(CorrectEpisodeTitleCommand.class);
      then(animeMetaService).should().correctEpisodeTitle(captor.capture());
      CorrectEpisodeTitleCommand command = captor.getValue();
      assertThat(command.animeId()).isEqualTo(21L);
      assertThat(command.episodeOrdinal()).isEqualTo(3);
      assertThat(command.field()).isEqualTo("ko");
      assertThat(command.value()).isEqualTo("역광의 해석");
      assertThat(command.actorName()).as("교정자 이름은 본문이 아니라 세션에서 온다").isEqualTo(ACCOUNT_ID);
    }

    /** 값의 뜻을 읽기 전에 끝난 요청이라 형식 슬러그다 — 화면은 이 값으로 「입력을 고쳐라」를 그린다. */
    @Test
    @DisplayName("회차 번호가 정수가 아니면 400 invalid-request이고 service를 부르지 않는다")
    void rejectsNonNumericOrdinal() {
      assertThat(
              mvc.put()
                  .uri("/v1/anime/21/metadata/episodes/abc")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"field\": \"ko\", \"value\": \"역광의 해석\"}")
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");

      then(animeMetaService).should(never()).correctEpisodeTitle(any());
    }

    private MvcTestResult putEpisodeTitle(String body) {
      return mvc.put()
          .uri("/v1/anime/21/metadata/episodes/3")
          .session(authenticatedSession())
          .contentType(MediaType.APPLICATION_JSON)
          .content(body)
          .exchange();
    }
  }

  @Nested
  @DisplayName("반영 실행")
  class Apply {

    /** 한 행이 실패해도 나머지가 반영되므로 응답이 성공·실패 하나로 접히지 않는다. */
    @Test
    @DisplayName("행별 결과가 사유와 함께 실린다")
    void serializesRowResults() {
      given(animeMetaService.apply(21L))
          .willReturn(
              new EpisodeApplyResult(
                  List.of(
                      new EpisodeApplyResult.Row(3, "applied", null),
                      new EpisodeApplyResult.Row(9, "skipped", "episode-absent"))));

      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/metadata/episodes/apply")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"results": [{"episodeOrdinal": 3, "outcome": "applied", "reason": null},
                           {"episodeOrdinal": 9, "outcome": "skipped", "reason": "episode-absent"}]}
              """);
    }
  }

  @Nested
  @DisplayName("소스 매핑 확정")
  class Confirm {

    /** 대상 세 값 중 소스측 키는 경로가, 소스 이름은 본문이 나른다 — 둘이 합쳐져야 확정 대상이 정해진다. */
    @Test
    @DisplayName("경로의 소스 키와 본문의 소스 이름이 함께 커맨드로 옮겨진다")
    void mapsPathAndBodyToCommand() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/metadata/source-mappings/s1e4/confirm")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"source\": \"tmdb\", \"episodeOrdinal\": 4}")
                  .exchange())
          .hasStatusOk()
          .bodyText()
          .isEmpty();

      ArgumentCaptor<ConfirmSourceMappingCommand> captor =
          ArgumentCaptor.forClass(ConfirmSourceMappingCommand.class);
      then(animeMetaService).should().confirmSourceMapping(captor.capture());
      ConfirmSourceMappingCommand command = captor.getValue();
      assertThat(command.animeId()).isEqualTo(21L);
      assertThat(command.source()).isEqualTo("tmdb");
      assertThat(command.sourceKey()).isEqualTo("s1e4");
      assertThat(command.episodeOrdinal()).isEqualTo(4);
      assertThat(command.actorName()).isEqualTo(ACCOUNT_ID);
    }

    /** 회차를 고르지 않은 확정은 형식 위반이다 — 그 판정을 service가 지므로 커맨드에는 부재가 그대로 실려야 한다. */
    @Test
    @DisplayName("회차를 고르지 않으면 커맨드에 null로 실린다")
    void carriesAbsentOrdinalAsNull() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/21/metadata/source-mappings/s1e4/confirm")
                  .session(authenticatedSession())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"source\": \"tmdb\"}")
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<ConfirmSourceMappingCommand> captor =
          ArgumentCaptor.forClass(ConfirmSourceMappingCommand.class);
      then(animeMetaService).should().confirmSourceMapping(captor.capture());
      assertThat(captor.getValue().episodeOrdinal()).isNull();
    }
  }

  @Nested
  @DisplayName("실패 응답")
  class Failures {

    /** 슬러그가 곧 화면의 분기 기준이다 — 형태가 흔들리면 사유 표시가 통째로 사라진다. */
    @Test
    @DisplayName("거절은 슬러그를 type에 실은 RFC 9457 형태다")
    void reportsRejectionAsProblemDetail() {
      given(animeMetaService.summary(anyLong()))
          .willThrow(
              com.yris.admin.animemeta.exception.AnimeMetaException.notFound("anime 21 is absent"));

      assertThat(mvc.get().uri("/v1/anime/21/metadata").session(authenticatedSession()).exchange())
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"not-found\", \"detail\": \"anime 21 is absent\"}");
    }
  }
}
