package com.yris.admin.publish.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.publish.dto.interdomain.command.PublishBlocksCommand;
import com.yris.admin.publish.dto.interdomain.query.ComparisonQuery;
import com.yris.admin.publish.dto.interdomain.query.PublishAxisQuery;
import com.yris.admin.publish.dto.interdomain.result.BlockPublishResult;
import com.yris.admin.publish.dto.interdomain.result.ComparisonResult;
import com.yris.admin.publish.dto.interdomain.result.MetaPublishResult;
import com.yris.admin.publish.dto.interdomain.result.PublishAxisResult;
import com.yris.admin.publish.exception.PublishException;
import com.yris.admin.publish.service.BlockPublishService;
import com.yris.admin.publish.service.MetaPublishService;
import com.yris.admin.publish.service.PublishAxisService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.ObjectMapper;

/**
 * 게시 축의 HTTP 경계 — <strong>계약 필드 이름과 상태코드가 그대로 나가는가</strong>.
 *
 * <p>service를 목으로 세운다. 판정 자체는 통합 테스트가 실제 두 표면 위에서 보고, 여기서 보는 것은 그 판정이 나른 값의 <strong>모양</strong>이다:
 * 값이 없는 자리가 생략되지 않고 {@code null}로 실리는가(화면의 스키마 검증이 그것을 기다린다), 부분 실패가 200으로 나가는가, 409 계열의 {@code
 * type}이 카탈로그 슬러그로 나가는가.
 */
@WebMvcTest(PublishController.class)
@Import(AdminSessionTestSupport.class)
class PublishControllerTest {

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @MockitoBean private PublishAxisService publishAxisService;

  @MockitoBean private MetaPublishService metaPublishService;

  @MockitoBean private BlockPublishService blockPublishService;

  @Nested
  @DisplayName("게시 축 조회")
  class Axis {

    @Test
    @DisplayName("여섯 묶음이 계약 필드 이름으로 실린다")
    void serializesEveryGroup() {
      given(publishAxisService.axis(any()))
          .willReturn(
              new PublishAxisResult(
                  new PublishAxisResult.Meta(Instant.parse("2026-08-27T00:00:00Z"), 12),
                  new PublishAxisResult.Boundary(12, 12, 812L),
                  "opened",
                  new PublishAxisResult.Metrics(20, 10, 6),
                  List.of(
                      new PublishAxisResult.Row(
                          "episode-summary",
                          "approved",
                          2,
                          new PublishAxisResult.PublishedVersion(
                              2, Instant.parse("2026-08-26T00:00:00Z")))),
                  List.of(new PublishAxisResult.PendingItem("42:12:ko:episode-summary", 3)),
                  new PublishAxisResult.ExcludedIsolated(1, List.of("oversize_400kb"))));

      assertThat(mvc.get().uri("/v1/anime/42/publish").session(authenticatedSession()).exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"meta": {"publishedAt": "2026-08-27T00:00:00Z", "loadedEpisodeCount": 12},
               "boundary": {"selected": 12, "max": 12, "episodeId": 812},
               "episodeVisibility": "opened",
               "metrics": {"generatedViews": 20, "published": 10, "pending": 6},
               "rows": [{"blockType": "episode-summary", "status": "approved", "signalCount": 2,
                         "currentPublished": {"version": 2, "publishedAt": "2026-08-26T00:00:00Z"}}],
               "pendingItems": [{"viewKey": "42:12:ko:episode-summary", "version": 3}],
               "excludedIsolated": {"count": 1, "reasons": ["oversize_400kb"]}}
              """);
    }

    /**
     * 값이 없는 자리를 <strong>생략하지 않고</strong> {@code null}로 싣는다.
     *
     * <p>화면의 스키마 검증이 «없을 수 있음»을 기다리므로, 키가 통째로 빠지면 «형태가 다르다»로 거절된다 — 미적재 작품이 정확히 그 상태다.
     */
    @Test
    @DisplayName("빈 값은 생략되지 않고 null로 실린다")
    void emptyValuesAreCarriedAsNull() throws Exception {
      given(publishAxisService.axis(any()))
          .willReturn(
              new PublishAxisResult(
                  new PublishAxisResult.Meta(null, 0),
                  new PublishAxisResult.Boundary(null, null, null),
                  null,
                  new PublishAxisResult.Metrics(0, 0, 0),
                  List.of(new PublishAxisResult.Row("timeline", "approved", 0, null)),
                  List.of(),
                  new PublishAxisResult.ExcludedIsolated(0, List.of())));

      String body =
          mvc.get()
              .uri("/v1/anime/42/publish")
              .session(authenticatedSession())
              .exchange()
              .getResponse()
              .getContentAsString();

      assertThat(objectMapper.readTree(body).get("meta").has("publishedAt")).isTrue();
      assertThat(objectMapper.readTree(body).get("meta").get("publishedAt").isNull()).isTrue();
      assertThat(objectMapper.readTree(body).get("boundary").get("max").isNull()).isTrue();
      assertThat(objectMapper.readTree(body).get("episodeVisibility").isNull()).isTrue();
      assertThat(objectMapper.readTree(body).get("rows").get(0).get("currentPublished").isNull())
          .isTrue();
    }

    /** 질의 파라미터를 문자열 그대로 넘긴다 — 형식·어휘 판정을 service가 지기 때문이다. */
    @Test
    @DisplayName("경계·언어를 문자열 그대로 service에 넘긴다")
    void passesQueryParametersThrough() {
      given(publishAxisService.axis(any())).willReturn(emptyAxis());

      mvc.get()
          .uri("/v1/anime/42/publish?boundary=7&lang=en")
          .session(authenticatedSession())
          .exchange();

      ArgumentCaptor<PublishAxisQuery> query = ArgumentCaptor.forClass(PublishAxisQuery.class);
      then(publishAxisService).should().axis(query.capture());
      assertThat(query.getValue().boundary()).isEqualTo("7");
      assertThat(query.getValue().lang()).isEqualTo("en");
    }

    /** 경로 변수가 양의 정수가 아니면 그 리소스를 가리키는 요청 자체가 성립하지 않는다. */
    @Test
    @DisplayName("작품 식별자가 양수가 아니면 400이고 service를 부르지 않는다")
    void nonPositiveAnimeIdIsRejected() {
      assertThat(mvc.get().uri("/v1/anime/0/publish").session(authenticatedSession()).exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo(ErrorCode.INVALID_REQUEST.getSlug());
      then(publishAxisService).should(never()).axis(any());
    }
  }

  @Nested
  @DisplayName("메타 게시")
  class Meta {

    @Test
    @DisplayName("시각과 증가분 셋이 실린다")
    void serializesTimestampAndCounts() {
      given(metaPublishService.publish(any()))
          .willReturn(new MetaPublishResult(Instant.parse("2026-08-27T00:00:00Z"), 1, 12, 12));

      assertThat(
              mvc.post()
                  .uri("/v1/anime/42/publish/meta")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"metaPublishedAt": "2026-08-27T00:00:00Z", "addedSeasonCount": 1,
               "addedEpisodeCount": 12, "addedTranslationCount": 12}
              """);
    }

    /**
     * 409 계열은 service가 카탈로그 슬러그로 던져야 계약대로 나간다.
     *
     * <p>{@code @Valid} 하나에 기대면 전역 어드바이스가 {@code type}을 {@code invalid-request}로 덮어 화면이 «메타부터 올려라»와
     * «요청이 틀렸다»를 가리지 못한다.
     */
    @Test
    @DisplayName("시즌 정합 거절의 type이 카탈로그 슬러그로 나간다")
    void conflictCarriesTheCatalogSlug() {
      given(metaPublishService.publish(any()))
          .willThrow(PublishException.seasonAxisUnresolved("season axis check 1 failed"));

      assertThat(
              mvc.post()
                  .uri("/v1/anime/42/publish/meta")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatus(HttpStatus.CONFLICT)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("season-axis-unresolved");
    }
  }

  @Nested
  @DisplayName("블록 게시")
  class Blocks {

    /** 부분 실패도 200이다 — 여섯 중 넷이 나갔는데 4xx를 내면 화면은 아무것도 안 나간 줄 안다(SD-4). */
    @Test
    @DisplayName("부분 실패도 200이고 실패 사유가 목록으로 실린다")
    void partialFailureIsStillOk() {
      given(blockPublishService.publish(any()))
          .willReturn(
              new BlockPublishResult(
                  List.of("42:12:ko:episode-summary"),
                  List.of(
                      new BlockPublishResult.Failure("42:12:en:episode-summary", "upload-failed")),
                  12));

      assertThat(
              mvc.post()
                  .uri("/v1/anime/42/publish/boundaries/12")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"published": ["42:12:ko:episode-summary"],
               "failed": [{"viewKey": "42:12:en:episode-summary", "reason": "upload-failed"}],
               "publishedCeiling": 12}
              """);
    }

    /** 수행자 이름은 세션에서만 온다 — 바디로 받으면 누구든 남의 이름으로 계약의 감사 열을 채운다. */
    @Test
    @DisplayName("수행자 이름을 세션에서 집어 명령에 싣는다")
    void actorComesFromTheSession() {
      given(blockPublishService.publish(any()))
          .willReturn(new BlockPublishResult(List.of(), List.of(), null));

      mvc.post()
          .uri("/v1/anime/42/publish/boundaries/12")
          .session(authenticatedSession())
          .exchange();

      ArgumentCaptor<PublishBlocksCommand> command =
          ArgumentCaptor.forClass(PublishBlocksCommand.class);
      then(blockPublishService).should().publish(command.capture());
      assertThat(command.getValue().actorName()).isNotBlank();
      assertThat(command.getValue().boundaryN()).isEqualTo(12);
    }

    /** 경계에 상한을 두지 않는다 — 적재 범위 밖이면 대기 0건이라 409로 답한다. */
    @Test
    @DisplayName("경계가 양수가 아니면 400이다")
    void nonPositiveBoundaryIsRejected() {
      assertThat(
              mvc.post()
                  .uri("/v1/anime/42/publish/boundaries/0")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST);
      then(blockPublishService).should(never()).publish(any());
    }
  }

  @Nested
  @DisplayName("판 비교")
  class Comparison {

    /**
     * 화면의 스키마가 기다리는 <strong>정확한 이름</strong>으로 나가는가.
     *
     * <p>이 단언이 이 파일에서 가장 값이 큰 자리다. 두 문서 어디에도 이 자리의 필드 이름을 정한 문장이 없어 FE·BE가 각자 정했고, 그 어긋남은 어느 층에서도
     * 예외를 내지 않은 채 <strong>모달만 통째로 접었다</strong> — 화면이 스키마 검증에 실패했을 때 서버는 이미 200을 낸 뒤였기 때문이다.
     */
    @Test
    @DisplayName("좌우 본문이 current·active 이름으로 나가고 블록 종류가 함께 실린다")
    void serializesBothSides() {
      given(publishAxisService.comparison(any()))
          .willReturn(
              new ComparisonResult(
                  "clue-board",
                  new ComparisonResult.Side(
                      1,
                      "published",
                      Instant.parse("2026-08-26T00:00:00Z"),
                      objectMapper.readTree("{\"view\": {\"note\": \"old\"}}")),
                  new ComparisonResult.Side(
                      3,
                      "approved",
                      null,
                      objectMapper.readTree("{\"view\": {\"note\": \"new\"}}"))));

      assertThat(
              mvc.get()
                  .uri("/v1/anime/42/publish/comparison?boundary=12&lang=ko&blockType=clue-board")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"blockType": "clue-board",
               "current": {"version": 1, "status": "published",
                           "publishedAt": "2026-08-26T00:00:00Z",
                           "payload": {"view": {"note": "old"}}},
               "active": {"version": 3, "status": "approved", "publishedAt": null,
                          "payload": {"view": {"note": "new"}}}}
              """);
    }

    /** 게시된 적 없는 블록은 <strong>왼쪽만</strong> 빈다 — 키가 통째로 빠지면 화면이 「형태가 다르다」로 거절한다. */
    @Test
    @DisplayName("왼쪽 없음은 생략이 아니라 null이다")
    void missingCurrentIsCarriedAsNull() throws Exception {
      given(publishAxisService.comparison(any()))
          .willReturn(
              new ComparisonResult(
                  "timeline",
                  null,
                  new ComparisonResult.Side(
                      1, "approved", null, objectMapper.readTree("{\"view\": {}}"))));

      String body =
          mvc.get()
              .uri("/v1/anime/42/publish/comparison?blockType=timeline")
              .session(authenticatedSession())
              .exchange()
              .getResponse()
              .getContentAsString();

      assertThat(objectMapper.readTree(body).has("current")).isTrue();
      assertThat(objectMapper.readTree(body).get("current").isNull()).isTrue();
      assertThat(objectMapper.readTree(body).get("active").isNull()).isFalse();
    }

    @Test
    @DisplayName("블록 종류를 그대로 넘긴다")
    void passesBlockTypeThrough() {
      given(publishAxisService.comparison(any()))
          .willReturn(
              new ComparisonResult(
                  "timeline",
                  null,
                  new ComparisonResult.Side(1, "approved", null, objectMapper.readTree("{}"))));

      mvc.get()
          .uri("/v1/anime/42/publish/comparison?blockType=timeline")
          .session(authenticatedSession())
          .exchange();

      ArgumentCaptor<ComparisonQuery> query = ArgumentCaptor.forClass(ComparisonQuery.class);
      then(publishAxisService).should().comparison(query.capture());
      assertThat(query.getValue().blockType()).isEqualTo("timeline");
      assertThat(query.getValue().boundary()).isNull();
    }
  }

  private static PublishAxisResult emptyAxis() {
    return new PublishAxisResult(
        new PublishAxisResult.Meta(null, 0),
        new PublishAxisResult.Boundary(null, null, null),
        null,
        new PublishAxisResult.Metrics(0, 0, 0),
        List.of(),
        List.of(),
        new PublishAxisResult.ExcludedIsolated(0, List.of()));
  }
}
