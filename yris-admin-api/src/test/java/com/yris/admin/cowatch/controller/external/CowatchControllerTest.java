package com.yris.admin.cowatch.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

import com.yris.admin.audit.dto.interdomain.result.AuditLogPageResult;
import com.yris.admin.audit.service.AuditLogQueryService;
import com.yris.admin.common.config.NetflixProviderProperties;
import com.yris.admin.common.config.TvingProviderProperties;
import com.yris.admin.common.image.ImageStore;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitlePageResult;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchTitleResult;
import com.yris.admin.cowatch.service.CowatchAnimeReader;
import com.yris.admin.cowatch.service.CowatchAuditTrail;
import com.yris.admin.cowatch.service.CowatchCollectService;
import com.yris.admin.cowatch.service.CowatchCoupangPlayService;
import com.yris.admin.cowatch.service.CowatchHistoryService;
import com.yris.admin.cowatch.service.CowatchTitleReader;
import com.yris.admin.cowatch.service.CowatchTitleReader.ListedTitle;
import com.yris.admin.cowatch.service.CowatchTitleService;
import com.yris.admin.cowatch.service.CowatchTitleWriter;
import com.yris.admin.cowatch.service.CowatchTitleWriter.WriteOutcome;
import com.yris.admin.cowatch.service.CowatchTvingService;
import com.yris.admin.cowatch.service.TmdbTitleKey;
import com.yris.admin.cowatch.service.TmdbTvClient;
import com.yris.admin.cowatch.service.WikidataClient;
import com.yris.admin.crossdb.cowatch.entity.CowatchEpisode;
import com.yris.admin.crossdb.cowatch.entity.CowatchTitle;
import com.yris.admin.crossdb.cowatch.entity.TitleKind;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.CannotCreateTransactionException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 같이보기 표면의 HTTP 경계 — 형식 검증 슬러그, 와이어 칸 이름·null 키, 확장 필드, DB 연결 실패 503(SPEC §4 케이스
 * 6·9·10·14·22·44c·44g·44h·68·74b·83b·93·95b·95c·122·128·148·149·173·191·206·208·209·211).
 *
 * <p>흐름 빈은 실물이다 — 형식 검증이 흐름 빈에 있으므로 그것을 가짜로 두면 이 층에서 볼 것이 사라진다. 흐름 빈의 협력자(DB 읽기·쓰기, 외부 클라이언트)만 가짜다.
 */
@WebMvcTest({
  CowatchTitleController.class,
  CowatchCollectController.class,
  CowatchHistoryController.class
})
@Import({
  AdminSessionTestSupport.class,
  CowatchCollectService.class,
  CowatchTvingService.class,
  CowatchCoupangPlayService.class,
  CowatchTitleService.class,
  CowatchHistoryService.class,
  CowatchControllerTest.NetflixConfig.class
})
class CowatchControllerTest {

  private static final Instant COLLECTED_AT = Instant.parse("2026-09-28T09:00:00Z");

  @Autowired private MockMvcTester mvc;
  @Autowired private ObjectMapper objectMapper;

  @MockitoBean private TmdbTvClient tmdbTvClient;
  @MockitoBean private WikidataClient wikidataClient;
  @MockitoBean private CowatchTitleReader reader;
  @MockitoBean private CowatchTitleWriter writer;
  @MockitoBean private CowatchAnimeReader animeReader;
  @MockitoBean private CowatchAuditTrail auditTrail;
  @MockitoBean private ImageStore imageStore;
  @MockitoBean private AuditLogQueryService auditLogQueryService;

  /** 넷플릭스 쿼리 설정 — 슬라이스는 설정 클래스를 끌어오지 않으므로 값을 직접 둔다(중첩 테스트 클래스도 보게 {@code @Import}로 건다). */
  @TestConfiguration
  static class NetflixConfig {

    @Bean
    NetflixProviderProperties netflixProviderProperties() {
      return new NetflixProviderProperties("11111111-2222-3333-4444-555555555555", 103);
    }

    /** TVING 웹 공개 설정 — 시험 값(SPEC-FDH-409-admin A1). 실제 값은 작업 0 뒤 yaml에 채운다. */
    @Bean
    TvingProviderProperties tvingProviderProperties() {
      return new TvingProviderProperties("k1", Map.of("param1", "S01"));
    }
  }

  @Nested
  @DisplayName("경로·연결")
  class PathAndConnection {

    @Test
    @DisplayName("케이스 6 — 경로 ID abc·0·-1은 400 invalid-request")
    void rejectsBadPathIds() {
      for (String id : List.of("abc", "0", "-1")) {
        assertSlug(get("/v1/cowatch-titles/" + id), HttpStatus.BAD_REQUEST, "invalid-request");
        assertSlug(
            put("/v1/cowatch-titles/12/episodes/" + id + "/runtime", "{\"runtimeSec\": 1}"),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
    }

    @Test
    @DisplayName("케이스 9 — 저장소 연결 예외는 503 upstream-unavailable")
    void mapsConnectionFailures() {
      willThrow(new DataAccessResourceFailureException("connection refused"))
          .given(reader)
          .detail(12L);
      willThrow(new CannotCreateTransactionException("could not open JPA EntityManager"))
          .given(reader)
          .snapshot(12L);

      assertSlug(
          get("/v1/cowatch-titles/12"), HttpStatus.SERVICE_UNAVAILABLE, "upstream-unavailable");
      assertSlug(
          post("/v1/cowatch-titles/12/netflix-refresh", refreshBody()),
          HttpStatus.SERVICE_UNAVAILABLE,
          "upstream-unavailable");
    }
  }

  @Nested
  @DisplayName("작품 조회 모양")
  class TitleShape {

    @Test
    @DisplayName("케이스 10 — §3.3 칸 전부, null도 키가 있고, 쓰기 result와 같은 모양이다")
    void keepsEveryKey() throws Exception {
      given(reader.detail(12L)).willReturn(frieren(null));
      given(writer.updateRuntime(eq(12L), eq(501L), eq(1_700), any()))
          .willReturn(new WriteOutcome(frieren(null), "장송의 프리렌", true, Map.of()));

      MvcTestResult detail = get("/v1/cowatch-titles/12");
      String body = detail.getResponse().getContentAsString();

      assertThat(detail).hasStatusOk();
      for (String key :
          List.of(
              "\"cowatchTitleId\":12",
              "\"tmdbId\":209867",
              "\"kind\":\"TV\"",
              "\"coverAssetUrl\":null",
              "\"bannerAssetUrl\":null",
              "\"status\":\"INCOMPLETE\"",
              "\"published\":true",
              "\"upcomingSkipped\":0",
              "\"lastCollectedAt\":\"2026-09-28T09:00:00Z\"",
              "\"lastCollectedBy\":\"admin-example\"",
              "\"lastError\":null",
              "\"anime\":null",
              "\"leftoverVideoIds\":[]",
              "\"airDate\":\"2023-09-29\"",
              "\"netflixVideoId\":null",
              "\"linkSource\":null",
              "\"goneVideoId\":81700025",
              "\"episodeId\":null",
              "\"tmdbEpisodeGroup\":null",
              "\"numberSource\":\"TMDB\"",
              "\"autoSeasonNumber\":1",
              "\"autoEpisodeNumber\":25",
              "\"tmdbSeasonNumber\":1",
              "\"tmdbEpisodeNumber\":25",
              "\"manuallyAdded\":false")) {
        assertThat(body).contains(key);
      }

      MvcTestResult written =
          put("/v1/cowatch-titles/12/episodes/501/runtime", "{\"runtimeSec\": 1700}");
      assertThat(written).hasStatusOk();
      JsonNode result =
          objectMapper.readTree(written.getResponse().getContentAsString()).path("result");
      assertThat(result).isEqualTo(objectMapper.readTree(body));
    }

    @Test
    @DisplayName("케이스 223 — 목록 거르기 autoRefresh=TRUE·yes·1은 400 invalid-query, 목록을 읽지 않는다")
    void rejectsBadAutoRefreshFilter() {
      for (String value : List.of("TRUE", "yes", "1")) {
        assertSlug(
            get("/v1/cowatch-titles?autoRefresh=" + value),
            HttpStatus.BAD_REQUEST,
            "invalid-query");
      }
      then(reader).should(never()).listAll(any());
    }

    @Test
    @DisplayName("케이스 122 — 목록 lastError엔 at이 없고, 작품 조회엔 at = lastCollectedAt")
    void lastErrorShapes() throws Exception {
      given(reader.detail(12L))
          .willReturn(
              frieren(
                  new CowatchTitleResult.LastError(
                      "NETFLIX", "netflix-changed", "stale", COLLECTED_AT)));
      given(reader.listAll(any()))
          .willReturn(
              List.of(
                  new ListedTitle(
                      new CowatchTitlePageResult.Item(
                          12L,
                          209_867L,
                          "TV",
                          "장송의 프리렌",
                          null,
                          "FAILED",
                          false,
                          38,
                          36,
                          38,
                          null,
                          COLLECTED_AT,
                          "admin-example",
                          new CowatchTitlePageResult.LastError(
                              "NETFLIX", "netflix-changed", "stale"),
                          List.of("WIKIDATA"),
                          1,
                          true,
                          List.of()),
                      COLLECTED_AT)));

      String list = get("/v1/cowatch-titles").getResponse().getContentAsString();
      String detail = get("/v1/cowatch-titles/12").getResponse().getContentAsString();

      assertThat(objectMapper.readTree(list).path("items").path(0).path("lastError").has("at"))
          .isFalse();
      assertThat(list)
          .contains(
              "\"kind\":\"TV\"",
              "\"animeLink\":null",
              "\"netflixFoundBy\":[\"WIKIDATA\"]",
              "\"netflixTitleCount\":1",
              "\"autoRefresh\":true",
              "\"totalCount\":1");
      assertThat(objectMapper.readTree(detail).path("lastError").path("at").asString())
          .isEqualTo("2026-09-28T09:00:00Z");
    }
  }

  @Nested
  @DisplayName("TMDB 입력")
  class TmdbInput {

    @Test
    @DisplayName("케이스 14 — 검색어 빈 값·공백만·101자는 400 invalid-query")
    void rejectsBadSearchQueries() {
      for (String query : List.of("", "   ", "가".repeat(101))) {
        assertSlug(
            mvc.get()
                .uri("/v1/cowatch-titles/tmdb-candidates")
                .param("query", query)
                .session(authenticatedSession())
                .exchange(),
            HttpStatus.BAD_REQUEST,
            "invalid-query");
      }
      assertSlug(
          get("/v1/cowatch-titles/tmdb-candidates"), HttpStatus.BAD_REQUEST, "invalid-query");
    }

    @Test
    @DisplayName(
        "케이스 22 — 미리보기 tmdbId abc·0은 400 invalid-query, 추가 본문 누락·\"x\"·소수는 400 invalid-request")
    void rejectsBadTmdbIds() {
      assertSlug(
          get("/v1/cowatch-titles/tmdb-preview?tmdbId=abc"),
          HttpStatus.BAD_REQUEST,
          "invalid-query");
      assertSlug(
          get("/v1/cowatch-titles/tmdb-preview?tmdbId=0"), HttpStatus.BAD_REQUEST, "invalid-query");
      for (String body :
          List.of("{}", "{\"tmdbId\": \"x\"}", "{\"tmdbId\": 1.5}", "{\"tmdbId\": null}")) {
        assertSlug(post("/v1/cowatch-titles", body), HttpStatus.BAD_REQUEST, "invalid-request");
      }
      then(tmdbTvClient).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName(
        "케이스 173 — 작품 추가 kind 없음·null은 TV로 본다 / \"ANIME\"·1은 400 invalid-request / 미리보기 kind=x는 400 invalid-query")
    void readsKind() {
      given(reader.liveIdByTmdbId(any())).willReturn(Optional.of(12L));
      for (String body : List.of("{\"tmdbId\": 209867}", "{\"tmdbId\": 209867, \"kind\": null}")) {
        assertSlug(post("/v1/cowatch-titles", body), HttpStatus.CONFLICT, "cowatch-title-exists");
      }
      then(reader).should(times(2)).liveIdByTmdbId(TmdbTitleKey.tv(209_867L));

      for (String body :
          List.of(
              "{\"tmdbId\": 209867, \"kind\": \"ANIME\"}",
              "{\"tmdbId\": 209867, \"kind\": 1}",
              "{\"tmdbId\": 209867, \"kind\": \"movie\"}")) {
        assertSlug(post("/v1/cowatch-titles", body), HttpStatus.BAD_REQUEST, "invalid-request");
      }
      assertSlug(
          get("/v1/cowatch-titles/tmdb-preview?tmdbId=12429&kind=x"),
          HttpStatus.BAD_REQUEST,
          "invalid-query");
      then(tmdbTvClient).shouldHaveNoInteractions();
      then(writer).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName(
        "케이스 179 — 배경 목록(#27) 와이어: backdrops[]의 filePath·width·height·imageUrl·thumbnailUrl, 없으면 []")
    void backdropsWireShape() throws Exception {
      given(reader.tmdbKey(12L)).willReturn(TmdbTitleKey.tv(209_867L));
      given(tmdbTvClient.fetchBackdrops(eq(TmdbTitleKey.tv(209_867L)), any()))
          .willReturn(
              new TmdbTvClient.Backdrops(
                  "/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg",
                  List.of(
                      new TmdbTvClient.BackdropImage(
                          "/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg", 3840, 2160, null))));
      given(reader.tmdbKey(40L)).willReturn(TmdbTitleKey.movie(12_429L));
      given(tmdbTvClient.fetchBackdrops(eq(TmdbTitleKey.movie(12_429L)), any()))
          .willReturn(new TmdbTvClient.Backdrops(null, List.of()));

      MvcTestResult result = get("/v1/cowatch-titles/12/tmdb-backdrops");
      JsonNode first =
          objectMapper
              .readTree(result.getResponse().getContentAsString())
              .path("backdrops")
              .path(0);

      assertThat(result).hasStatusOk();
      assertThat(first.path("filePath").asString()).isEqualTo("/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg");
      assertThat(first.path("width").asInt()).isEqualTo(3840);
      assertThat(first.path("height").asInt()).isEqualTo(2160);
      assertThat(first.path("imageUrl").asString())
          .isEqualTo("https://image.tmdb.org/t/p/original/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg");
      assertThat(first.path("thumbnailUrl").asString())
          .isEqualTo("https://image.tmdb.org/t/p/w300/rBOnrVlck7BIlGeWVlzYiZeg4l2.jpg");
      assertThat(get("/v1/cowatch-titles/40/tmdb-backdrops"))
          .hasStatusOk()
          .bodyJson()
          .isEqualTo("{\"backdrops\": []}");
      then(writer).shouldHaveNoInteractions();
      then(auditTrail).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("409 cowatch-title-exists의 확장 필드 cowatchTitleId는 본문 최상위에 있다(web 알림 1)")
    void exposesExistingTitleIdAtTopLevel() {
      given(reader.liveIdByTmdbId(TmdbTitleKey.tv(209_867L))).willReturn(Optional.of(12L));

      MvcTestResult result = post("/v1/cowatch-titles", "{\"tmdbId\": 209867}");

      assertSlug(result, HttpStatus.CONFLICT, "cowatch-title-exists");
      assertThat(result).bodyJson().extractingPath("$.cowatchTitleId").isEqualTo(12);
    }
  }

  @Nested
  @DisplayName("넷플릭스 올리기")
  class NetflixUpload {

    @Test
    @DisplayName(
        "케이스 44c — netflixTitleId \"81726714\"·81726714.5, videoId \"1\", number null은 400 invalid-request, 쓰기 없음")
    void rejectsNonIntegerFields() {
      for (String collected :
          List.of(
              collected("\"81726714\"", "81700001", "1"),
              collected("81726714.5", "81700001", "1"),
              collected("81726714", "\"1\"", "1"),
              collected("81726714", "81700001", "null"))) {
        assertSlug(
            post(
                "/v1/cowatch-titles/12/netflix-titles",
                "{\"collected\": %s, \"foundBy\": \"WIKIDATA\", \"extensionVersion\": \"0.1.0\"}"
                    .formatted(collected)),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(reader).shouldHaveNoInteractions();
      then(writer).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("케이스 44g — extensionVersion 없음·\"0.1\"·\"v0.1.0\"·21자는 400, \"0.1.0\"은 통과")
    void checksExtensionVersion() {
      for (String version :
          List.of(
              "",
              ", \"extensionVersion\": \"0.1\"",
              ", \"extensionVersion\": \"v0.1.0\"",
              ", \"extensionVersion\": \"1111111111.111111.111\"")) {
        assertSlug(
            post(
                "/v1/cowatch-titles/12/netflix-previews",
                "{\"collected\": %s%s}".formatted(collected("81726714", "81700001", "1"), version)),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(reader).shouldHaveNoInteractions();

      given(reader.snapshot(12L)).willReturn(snapshot());
      assertThat(
              post(
                  "/v1/cowatch-titles/12/netflix-previews",
                  "{\"collected\": %s, \"extensionVersion\": \"0.1.0\"}"
                      .formatted(collected("81726714", "81700001", "1"))))
          .hasStatusOk();
    }

    @Test
    @DisplayName(
        "케이스 44h — 미리 모으기·다시 수집에 Content-Type text/plain은 415, type invalid-request, 서비스 호출 없음")
    void rejectsNonJsonBodies() {
      for (String path : List.of("netflix-previews", "netflix-refresh")) {
        assertSlug(
            mvc.post()
                .uri("/v1/cowatch-titles/12/" + path)
                .session(authenticatedSession())
                .contentType(MediaType.TEXT_PLAIN)
                .content(refreshBody())
                .exchange(),
            HttpStatus.UNSUPPORTED_MEDIA_TYPE,
            "invalid-request");
      }
      then(reader).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("케이스 68 — foundBy 누락·AUTO는 400 invalid-request")
    void rejectsBadFoundBy() {
      String collected = collected("81726714", "81700001", "1");
      for (String body :
          List.of(
              "{\"collected\": %s, \"extensionVersion\": \"0.1.0\"}".formatted(collected),
              "{\"collected\": %s, \"foundBy\": \"AUTO\", \"extensionVersion\": \"0.1.0\"}"
                  .formatted(collected))) {
        assertSlug(
            post("/v1/cowatch-titles/12/netflix-titles", body),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(writer).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName(
        "케이스 83b — 직접 넣기 netflixVideoId 없음·\"81700026\"·0, extensionVersion 없음은 400 invalid-request, 칸 그대로")
    void rejectsBadLinkBodies() {
      for (String body :
          List.of(
              "{\"ownerNetflixTitleId\": 81726714, \"extensionVersion\": \"0.1.0\"}",
              "{\"netflixVideoId\": \"81700026\", \"ownerNetflixTitleId\": 81726714, \"extensionVersion\": \"0.1.0\"}",
              "{\"netflixVideoId\": 0, \"ownerNetflixTitleId\": 81726714, \"extensionVersion\": \"0.1.0\"}",
              "{\"netflixVideoId\": 81700026, \"ownerNetflixTitleId\": 81726714}")) {
        assertSlug(
            put("/v1/cowatch-titles/12/episodes/526/netflix-link", body),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(writer).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName(
        "케이스 74b — code typo·입력 거부 reason 없음/NOT_EPISODE/OTHER_TITLE·접속 불가 ID null·구조 변경 reason은 400, 이력 그대로")
    void rejectsBadFailureReports() {
      for (String report :
          List.of(
              "\"code\": \"typo\", \"reason\": null, \"netflixTitleId\": 81726714",
              "\"code\": \"netflix-input-rejected\", \"reason\": null, \"netflixTitleId\": 81726714",
              "\"code\": \"netflix-input-rejected\", \"reason\": \"NOT_EPISODE\", \"netflixTitleId\": 81726714",
              "\"code\": \"netflix-input-rejected\", \"reason\": \"OTHER_TITLE\", \"netflixTitleId\": 81726714",
              "\"code\": \"netflix-unavailable\", \"reason\": null, \"netflixTitleId\": null",
              "\"code\": \"netflix-changed\", \"reason\": \"NOT_FOUND\", \"netflixTitleId\": 81726714")) {
        assertSlug(
            post(
                "/v1/cowatch-titles/12/netflix-refresh-failures",
                "{%s, \"extensionVersion\": \"0.1.0\"}".formatted(report)),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(reader).shouldHaveNoInteractions();
      then(writer).shouldHaveNoInteractions();
      then(auditTrail).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("422 netflix-input-rejected의 reason·netflixTitleId는 최상위이고 null이어도 키가 있다(web 알림 1)")
    void exposesRejectReasonAtTopLevel() throws Exception {
      CowatchEpisode episode = CowatchEpisode.fromTmdb(12L, 1, 26, 26, COLLECTED_AT);
      ReflectionTestUtils.setField(episode, "id", 526L);
      given(reader.snapshot(12L))
          .willReturn(
              new CowatchTitleReader.Snapshot(
                  frierenTitle(), List.of(), List.of(episode), List.of(), List.of()));

      MvcTestResult result =
          put(
              "/v1/cowatch-titles/12/episodes/526/netflix-link",
              "{\"netflixVideoId\": 81700026, \"ownerNetflixTitleId\": 81726714, \"extensionVersion\": \"0.1.0\"}");

      assertSlug(result, HttpStatus.UNPROCESSABLE_CONTENT, "netflix-input-rejected");
      assertThat(result).bodyJson().extractingPath("$.reason").isEqualTo("NO_ATTACHED_TITLE");
      assertThat(result.getResponse().getContentAsString()).contains("\"netflixTitleId\":null");
    }

    @Test
    @DisplayName(
        "케이스 95b — GET ~/netflix-config는 설정값 {videosQueryId, videosQueryVersion}이고 {cowatchTitleId} 경로로 읽히지 않는다")
    void servesNetflixConfig() {
      MvcTestResult result = get("/v1/cowatch-titles/netflix-config");

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.videosQueryId")
          .isEqualTo("11111111-2222-3333-4444-555555555555");
      assertThat(result).bodyJson().extractingPath("$.videosQueryVersion").isEqualTo(103);
      then(reader).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("케이스 95c — 제목 조회 경로 GET ~/12/netflix-episode-titles는 매핑이 없다(404 또는 405)")
    void removesEpisodeTitlesPath() {
      MvcTestResult result = get("/v1/cowatch-titles/12/netflix-episode-titles");

      assertThat(result.getResponse().getStatus()).isIn(404, 405);
      then(reader).shouldHaveNoInteractions();
    }
  }

  @Nested
  @DisplayName("본문 형식")
  class Bodies {

    @Test
    @DisplayName("케이스 93 — 러닝타임 0·-5·1.5·\"abc\"·키 없음은 400 invalid-request, 쓰기 없음")
    void rejectsBadRuntime() {
      for (String body :
          List.of(
              "{\"runtimeSec\": 0}",
              "{\"runtimeSec\": -5}",
              "{\"runtimeSec\": 1.5}",
              "{\"runtimeSec\": \"abc\"}",
              "{}",
              "{\"runtimeSec\": 3000000000}")) {
        assertSlug(
            put("/v1/cowatch-titles/12/episodes/501/runtime", body),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(writer).should(never()).updateRuntime(anyLong(), anyLong(), any(), any());
    }

    @Test
    @DisplayName("러닝타임 null은 TMDB 값으로 되돌리기다 — 400이 아니다")
    void acceptsNullRuntime() {
      given(writer.updateRuntime(eq(12L), eq(501L), eq(null), any()))
          .willReturn(new WriteOutcome(frieren(null), "장송의 프리렌", false, Map.of()));

      assertThat(put("/v1/cowatch-titles/12/episodes/501/runtime", "{\"runtimeSec\": null}"))
          .hasStatusOk();
    }

    @Test
    @DisplayName("케이스 128 — 공개 본문 published 없음·\"yes\"·\"true\"는 400 invalid-request")
    void rejectsBadPublication() {
      for (String body : List.of("{}", "{\"published\": \"yes\"}", "{\"published\": \"true\"}")) {
        assertSlug(
            put("/v1/cowatch-titles/12/publication", body),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
    }

    @Test
    @DisplayName(
        "케이스 221 — 정기 갱신 본문 autoRefresh 키 없음·null·\"true\"·1은 400 invalid-request, 쓰기·이력 없음")
    void rejectsBadAutoRefresh() {
      for (String body :
          List.of(
              "{}",
              "{\"autoRefresh\": null}",
              "{\"autoRefresh\": \"true\"}",
              "{\"autoRefresh\": 1}")) {
        assertSlug(
            put("/v1/cowatch-titles/12/auto-refresh", body),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(writer).shouldHaveNoInteractions();
      then(auditTrail).shouldHaveNoInteractions();
    }
  }

  @Nested
  @DisplayName("시즌·화 번호")
  class Numbering {

    @Test
    @DisplayName(
        "케이스 208 — #30 키 없음·하나만 null·0·100001·1.5·\"2\", #29 키 없음·123·대문자·23자는 400 invalid-request, 쓰기 없음")
    void rejectsBadNumberBodies() {
      for (String body :
          List.of(
              "{}",
              "{\"seasonNumber\": 2}",
              "{\"seasonNumber\": null, \"episodeNumber\": 1}",
              "{\"seasonNumber\": 0, \"episodeNumber\": 1}",
              "{\"seasonNumber\": 1, \"episodeNumber\": 100001}",
              "{\"seasonNumber\": 1.5, \"episodeNumber\": 1}",
              "{\"seasonNumber\": \"2\", \"episodeNumber\": 1}")) {
        assertSlug(
            put("/v1/cowatch-titles/12/episodes/501/number", body),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      for (String body :
          List.of(
              "{}",
              "{\"groupId\": 123}",
              "{\"groupId\": \"679231EBA8CE3489CEB57EFC\"}",
              "{\"groupId\": \"679231eba8ce3489ceb57ef\"}")) {
        assertSlug(
            put("/v1/cowatch-titles/12/tmdb-episode-group", body),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(writer).shouldHaveNoInteractions();
      then(reader).shouldHaveNoInteractions();
      then(tmdbTvClient).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName(
        "케이스 211 — #31 runtimeSec 없음·null·0, seasonNumber 0, airDate 13월·숫자, titleKo 501자·숫자는 400 invalid-request")
    void rejectsBadAddBodies() {
      String valid =
          "\"seasonNumber\": 2, \"episodeNumber\": 11, \"titleKo\": null, \"titleEn\": null";
      for (String body :
          List.of(
              "{" + valid + ", \"airDate\": null}",
              "{" + valid + ", \"runtimeSec\": null}",
              "{" + valid + ", \"runtimeSec\": 0}",
              "{\"seasonNumber\": 0, \"episodeNumber\": 11, \"runtimeSec\": 1500}",
              "{" + valid + ", \"runtimeSec\": 1500, \"airDate\": \"2026-13-01\"}",
              "{" + valid + ", \"runtimeSec\": 1500, \"airDate\": 20260401}",
              "{\"seasonNumber\": 2, \"episodeNumber\": 11, \"runtimeSec\": 1500, \"titleKo\": \""
                  + "가".repeat(501)
                  + "\"}",
              "{\"seasonNumber\": 2, \"episodeNumber\": 11, \"runtimeSec\": 1500, \"titleKo\": 7}")) {
        assertSlug(
            post("/v1/cowatch-titles/12/episodes", body),
            HttpStatus.BAD_REQUEST,
            "invalid-request");
      }
      then(writer).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("케이스 209 — #31 응답은 result와 새 cowatchEpisodeId, 제목 키가 없어도 받는다")
    void returnsNewEpisodeId() throws Exception {
      given(
              writer.addEpisode(
                  eq(12L),
                  any(),
                  eq(1_500),
                  eq(null),
                  eq(null),
                  eq(LocalDate.of(2026, 4, 3)),
                  any()))
          .willReturn(
              new CowatchTitleWriter.AddOutcome(
                  new WriteOutcome(frieren(null), "장송의 프리렌", true, Map.of()), 539L));

      MvcTestResult result =
          post(
              "/v1/cowatch-titles/12/episodes",
              "{\"seasonNumber\": 2, \"episodeNumber\": 11, \"runtimeSec\": 1500,"
                  + " \"airDate\": \"2026-04-03\"}");

      assertThat(result).hasStatusOk();
      JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
      assertThat(body.path("cowatchEpisodeId").asLong()).isEqualTo(539L);
      assertThat(body.path("result").path("cowatchTitleId").asLong()).isEqualTo(12L);
    }

    @Test
    @DisplayName(
        "케이스 191·206 — 409 cowatch-episode-number-conflict는 확장 칸 conflicts를 싣고, 새 회차 ID는 null 키로 둔다")
    void carriesConflicts() throws Exception {
      Map<String, Object> holder = new java.util.LinkedHashMap<>();
      holder.put("cowatchEpisodeId", 530L);
      holder.put("tmdbSeasonNumber", 1);
      holder.put("tmdbEpisodeNumber", 30);
      Map<String, Object> newcomer = new java.util.LinkedHashMap<>();
      newcomer.put("cowatchEpisodeId", null);
      newcomer.put("tmdbSeasonNumber", null);
      newcomer.put("tmdbEpisodeNumber", null);
      Map<String, Object> conflict = new java.util.LinkedHashMap<>();
      conflict.put("seasonNumber", 2);
      conflict.put("episodeNumber", 1);
      conflict.put("episodes", List.of(holder, newcomer));
      willThrow(
              com.yris.admin.cowatch.exception.CowatchException.episodeNumberConflict(
                  List.of(conflict)))
          .given(writer)
          .changeEpisodeNumber(eq(12L), eq(529L), any(), any());

      MvcTestResult result =
          put(
              "/v1/cowatch-titles/12/episodes/529/number",
              "{\"seasonNumber\": 2, \"episodeNumber\": 1}");

      assertSlug(result, HttpStatus.CONFLICT, "cowatch-episode-number-conflict");
      JsonNode episodes =
          objectMapper
              .readTree(result.getResponse().getContentAsString())
              .path("conflicts")
              .path(0)
              .path("episodes");
      assertThat(episodes.path(0).path("cowatchEpisodeId").asLong()).isEqualTo(530L);
      assertThat(episodes.path(1).has("cowatchEpisodeId")).isTrue();
      assertThat(episodes.path(1).path("cowatchEpisodeId").isNull()).isTrue();
      then(auditTrail).shouldHaveNoInteractions();
    }
  }

  @Nested
  @DisplayName("이력")
  class History {

    @Test
    @DisplayName("케이스 148 — action=typo·titleId=abc는 400 invalid-query")
    void rejectsBadHistoryQueries() {
      assertSlug(
          get("/v1/cowatch-titles/history?action=typo"), HttpStatus.BAD_REQUEST, "invalid-query");
      assertSlug(
          get("/v1/cowatch-titles/history?titleId=abc"), HttpStatus.BAD_REQUEST, "invalid-query");
      assertSlug(
          get("/v1/cowatch-titles/history?size=201"), HttpStatus.BAD_REQUEST, "invalid-query");
    }

    @Test
    @DisplayName("케이스 149 — detail은 문자열이 아니라 JSON 객체이고, 비었으면 null. 시각은 UTC Z(web 알림 2·3)")
    void rendersDetailAsObject() throws Exception {
      given(auditLogQueryService.page(any()))
          .willReturn(
              new AuditLogPageResult(
                  List.of(
                      new AuditLogPageResult.Entry(
                          901L,
                          Instant.parse("2026-09-29T03:00:00Z"),
                          "admin-example",
                          "cowatch_title.runtime_update",
                          12L,
                          "장송의 프리렌",
                          "{\"cowatchEpisodeId\": 501, \"from\": {\"runtimeSec\": 1680}}"),
                      new AuditLogPageResult.Entry(
                          900L,
                          Instant.parse("2026-09-29T02:00:00Z"),
                          "admin-example",
                          "cowatch_title.unpublish",
                          12L,
                          "장송의 프리렌",
                          null)),
                  2));

      MvcTestResult result = get("/v1/cowatch-titles/history?titleId=12");
      JsonNode items =
          objectMapper.readTree(result.getResponse().getContentAsString()).path("items");

      assertThat(result).hasStatusOk();
      assertThat(items.path(0).path("detail").isObject()).isTrue();
      assertThat(items.path(0).path("detail").path("from").path("runtimeSec").asInt())
          .isEqualTo(1_680);
      assertThat(items.path(1).path("detail").isNull()).isTrue();
      assertThat(items.path(0).path("createdAt").asString()).isEqualTo("2026-09-29T03:00:00Z");
      assertThat(items.path(0).path("cowatchTitleId").asLong()).isEqualTo(12L);
    }
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  private static CowatchTitleResult frieren(CowatchTitleResult.LastError lastError) {
    return new CowatchTitleResult(
        12L,
        209_867L,
        "TV",
        "장송의 프리렌",
        "Frieren: Beyond Journey's End",
        null,
        null,
        lastError == null ? "INCOMPLETE" : "FAILED",
        true,
        0,
        false,
        COLLECTED_AT,
        "admin-example",
        lastError,
        List.of(new CowatchTitleResult.NetflixTitle(81_726_714L, "WIKIDATA", false, List.of())),
        List.of(),
        List.of(),
        null,
        null,
        List.of(
            new CowatchTitleResult.Episode(
                525L,
                25,
                1,
                25,
                "TMDB",
                1,
                25,
                1,
                25,
                false,
                "25화",
                "Episode 25",
                LocalDate.of(2023, 9, 29),
                26,
                1_680,
                "TMDB",
                null,
                81_726_714L,
                null,
                81_700_025L,
                false,
                null,
                List.of())));
  }

  private static CowatchTitle frierenTitle() {
    return CowatchTitle.collected(
        TitleKind.TV, 209_867L, "장송의 프리렌", null, 0, COLLECTED_AT, "admin-example");
  }

  private static CowatchTitleReader.Snapshot snapshot() {
    return new CowatchTitleReader.Snapshot(
        frierenTitle(), List.of(), List.of(), List.of(), List.of());
  }

  /** {@code CollectedTitle} 한 벌 — 칸 값은 JSON 원문 그대로 끼운다(형식 위반을 만들려고). */
  private static String collected(String netflixTitleId, String videoId, String number) {
    return ("{\"netflixTitleId\": %s, \"title\": \"장송의 프리렌\", \"episodes\": [{\"videoId\": %s,"
            + " \"seasonName\": \"시즌 1\", \"number\": %s, \"title\": \"1화\"}]}")
        .formatted(netflixTitleId, videoId, number);
  }

  private static String refreshBody() {
    return "{\"collected\": [], \"manualChecks\": [], \"extensionVersion\": \"0.1.0\"}";
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(authenticatedSession()).exchange();
  }

  private MvcTestResult post(String uri, String body) {
    var request = mvc.post().uri(uri).session(authenticatedSession());
    if (body != null) {
      request = request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
    return request.exchange();
  }

  private MvcTestResult put(String uri, String body) {
    return mvc.put()
        .uri(uri)
        .session(authenticatedSession())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private static void assertSlug(MvcTestResult result, HttpStatus status, String slug) {
    assertThat(result).hasStatus(status).bodyJson().extractingPath("$.type").isEqualTo(slug);
  }
}
