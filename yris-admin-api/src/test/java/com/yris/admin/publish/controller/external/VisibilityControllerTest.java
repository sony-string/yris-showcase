package com.yris.admin.publish.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.yris.admin.publish.dto.interdomain.command.UpdateEpisodeVisibilityCommand;
import com.yris.admin.publish.dto.interdomain.command.UpdateListBadgeCommand;
import com.yris.admin.publish.dto.interdomain.result.ListBadgeResult;
import com.yris.admin.publish.dto.interdomain.result.VisibilityResult;
import com.yris.admin.publish.dto.interdomain.result.VisibilityToggleResult;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.VisibilityService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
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
 * 공개 축의 HTTP 경계.
 *
 * <p>두 토글의 경로가 <strong>다른 리소스를 가리킨다</strong>는 것이 여기서 확인할 사실이다 — 회차는 작품의 서브리소스라 경로에 작품이 함께 있고, 그 덕분에
 * 남의 작품의 회차를 짚는 요청이 소속 판정을 거친다.
 *
 * <p>목록 강조 변경은 바디의 키 누락과 {@code null}이 service까지 갈린 채 가는지를 본다.
 */
@WebMvcTest(VisibilityController.class)
@Import(AdminSessionTestSupport.class)
class VisibilityControllerTest {

  @Autowired private MockMvcTester mvc;

  @MockitoBean private VisibilityService visibilityService;

  @Test
  @DisplayName("공개 축 조회에 작품 상태와 사라질 게시본 건수가 실린다")
  void serializesVisibilityAxis() {
    given(visibilityService.read(42L)).willReturn(new VisibilityResult("opened", 10, "new"));

    assertThat(mvc.get().uri("/v1/anime/42/visibility").session(authenticatedSession()).exchange())
        .hasStatusOk()
        .bodyJson()
        .isEqualTo("{\"status\": \"opened\", \"publishedViewCount\": 10, \"listBadge\": \"new\"}");
  }

  /** 강조가 없어도 키를 뺀 채 나가지 않는다 — 화면은 키 부재와 null을 같은 「없음」으로 읽지만 계약은 늘 싣는 것이다. */
  @Test
  @DisplayName("강조가 없으면 listBadge가 null로 실린다")
  void serializesAbsentBadgeAsNull() {
    given(visibilityService.read(42L)).willReturn(new VisibilityResult("closed", 0, null));

    assertThat(mvc.get().uri("/v1/anime/42/visibility").session(authenticatedSession()).exchange())
        .hasStatusOk()
        .bodyJson()
        .isEqualTo("{\"status\": \"closed\", \"publishedViewCount\": 0, \"listBadge\": null}");
  }

  @Test
  @DisplayName("목록 강조 변경은 저장된 값 하나만 돌려준다")
  void listBadgeReturnsTheStoredValue() {
    given(visibilityService.updateListBadge(any())).willReturn(new ListBadgeResult("update"));

    assertThat(putListBadge("{\"listBadge\": \"update\"}"))
        .hasStatusOk()
        .bodyJson()
        .isEqualTo("{\"listBadge\": \"update\"}");
  }

  @Test
  @DisplayName("강조를 끄면 응답의 listBadge가 null로 실린다")
  void turningOffReturnsNull() {
    given(visibilityService.updateListBadge(any())).willReturn(new ListBadgeResult(null));

    assertThat(putListBadge("{\"listBadge\": null}"))
        .hasStatusOk()
        .bodyJson()
        .isEqualTo("{\"listBadge\": null}");
  }

  /** 키 누락과 null이 service까지 다른 모양으로 가야 «누락은 400, null은 끄기»가 성립한다. */
  @Test
  @DisplayName("키 누락은 Java null로, JSON null은 null 노드로 명령에 실린다")
  void bodyKeepsMissingKeyApartFromNull() {
    given(visibilityService.updateListBadge(any())).willReturn(new ListBadgeResult(null));
    ArgumentCaptor<UpdateListBadgeCommand> command =
        ArgumentCaptor.forClass(UpdateListBadgeCommand.class);

    putListBadge("{}");
    putListBadge("{\"listBadge\": null}");
    putListBadge("{\"listBadge\": \"new\"}");

    then(visibilityService).should(times(3)).updateListBadge(command.capture());
    List<UpdateListBadgeCommand> commands = command.getAllValues();
    assertThat(commands).extracting(UpdateListBadgeCommand::animeId).containsOnly(42L);
    assertThat(commands.get(0).listBadge()).as("키 누락").isNull();
    assertThat(commands.get(1).listBadge()).as("JSON null").isNotNull();
    assertThat(commands.get(1).listBadge().isNull()).isTrue();
    assertThat(commands.get(2).listBadge().stringValue()).isEqualTo("new");
  }

  @Test
  @DisplayName("목록 강조의 어휘 위반은 400 invalid-request로 나간다")
  void listBadgeVocabularyViolationCarriesTheSlug() {
    given(visibilityService.updateListBadge(any()))
        .willThrow(
            PublishException.invalidRequest("listBadge must be one of [new, update] or null"));

    assertThat(putListBadge("{\"listBadge\": \"NEW\"}"))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }

  @Test
  @DisplayName("없는 작품의 목록 강조 변경은 404 anime-not-found다")
  void listBadgeOnUnknownAnimeIsNotFound() {
    given(visibilityService.updateListBadge(any()))
        .willThrow(PublishException.animeNotFound("anime 42 does not exist"));

    assertThat(putListBadge("{\"listBadge\": \"new\"}"))
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("anime-not-found");
  }

  @Test
  @DisplayName("본문이 비면 400이고 service를 부르지 않는다")
  void emptyBodyIsRejected() {
    assertThat(putListBadge(""))
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
    then(visibilityService).should(never()).updateListBadge(any());
  }

  @Test
  @DisplayName("작품 토글은 바뀐 값 하나만 돌려준다")
  void animeToggleReturnsOnlyItsOwnAxis() {
    given(visibilityService.updateAnime(any())).willReturn(new VisibilityToggleResult("closed"));

    assertThat(
            mvc.put()
                .uri("/v1/anime/42/visibility")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"closed\"}")
                .session(authenticatedSession())
                .exchange())
        .hasStatusOk()
        .bodyJson()
        .isEqualTo("{\"status\": \"closed\"}");
  }

  /** 회차는 작품의 서브리소스다 — 경로가 둘을 함께 담아야 소속 판정이 성립한다. */
  @Test
  @DisplayName("회차 토글은 작품과 회차를 함께 명령에 싣는다")
  void episodeToggleCarriesBothIdentifiers() {
    given(visibilityService.updateEpisode(any())).willReturn(new VisibilityToggleResult("closed"));

    mvc.put()
        .uri("/v1/anime/42/episodes/812/visibility")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"status\": \"closed\"}")
        .session(authenticatedSession())
        .exchange();

    ArgumentCaptor<UpdateEpisodeVisibilityCommand> command =
        ArgumentCaptor.forClass(UpdateEpisodeVisibilityCommand.class);
    then(visibilityService).should().updateEpisode(command.capture());
    assertThat(command.getValue().animeId()).isEqualTo(42);
    assertThat(command.getValue().episodeId()).isEqualTo(812);
    assertThat(command.getValue().status()).isEqualTo("closed");
  }

  /** 케이스 87 — 409가 400으로 새지 않고, 확장 필드가 본문에 실린다(화면이 그 이름으로 빈 언어를 그린다). */
  @Test
  @DisplayName("제목 빈 작품 공개는 409 anime-title-missing과 missingLanguages로 나간다")
  void titleMissingCarriesSlugAndLanguages() {
    given(visibilityService.updateAnime(any()))
        .willThrow(
            PublishException.animeTitleMissing(
                "anime 42 cannot be opened: title missing for [en]", List.of("en")));

    assertThat(
            mvc.put()
                .uri("/v1/anime/42/visibility")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"opened\"}")
                .session(authenticatedSession())
                .exchange())
        .hasStatus(HttpStatus.CONFLICT)
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"type": "anime-title-missing", "missingLanguages": ["en"]}
            """);
  }

  /** 어휘 판정은 service가 진다 — 그래야 카탈로그 슬러그가 응답에 나온다. */
  @Test
  @DisplayName("어휘 밖 상태 값의 type이 카탈로그 슬러그로 나간다")
  void unknownStatusCarriesTheCatalogSlug() {
    given(visibilityService.updateAnime(any()))
        .willThrow(PublishException.invalidRequest("status must be one of [opened, closed]"));

    assertThat(
            mvc.put()
                .uri("/v1/anime/42/visibility")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"OPENED\"}")
                .session(authenticatedSession())
                .exchange())
        .hasStatus(HttpStatus.BAD_REQUEST)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-request");
  }

  @Test
  @DisplayName("회차 식별자가 양수가 아니면 400이고 service를 부르지 않는다")
  void nonPositiveEpisodeIdIsRejected() {
    assertThat(
            mvc.put()
                .uri("/v1/anime/42/episodes/0/visibility")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"closed\"}")
                .session(authenticatedSession())
                .exchange())
        .hasStatus(HttpStatus.BAD_REQUEST);
    then(visibilityService).should(never()).updateEpisode(any());
  }

  @Test
  @DisplayName("그 작품에 없는 회차는 404 episode-not-found다")
  void foreignEpisodeIsNotFound() {
    given(visibilityService.updateEpisode(any()))
        .willThrow(PublishException.episodeNotFound("episode 812 does not belong to anime 42"));

    assertThat(
            mvc.put()
                .uri("/v1/anime/42/episodes/812/visibility")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"closed\"}")
                .session(authenticatedSession())
                .exchange())
        .hasStatus(HttpStatus.NOT_FOUND)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("episode-not-found");
    then(visibilityService).should(never()).read(anyLong());
  }

  private MvcTestResult putListBadge(String body) {
    return mvc.put()
        .uri("/v1/anime/42/list-badge")
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .session(authenticatedSession())
        .exchange();
  }
}
