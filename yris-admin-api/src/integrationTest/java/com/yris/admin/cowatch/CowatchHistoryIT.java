package com.yris.admin.cowatch;

import static com.yris.admin.cowatch.CowatchFixtures.FRIEREN_NETFLIX;
import static com.yris.admin.cowatch.CowatchFixtures.collected;
import static com.yris.admin.cowatch.CowatchFixtures.frierenShow;
import static com.yris.admin.cowatch.CowatchFixtures.manualChecks;
import static com.yris.admin.cowatch.CowatchFixtures.netflix;
import static com.yris.admin.cowatch.CowatchFixtures.video;
import static com.yris.admin.cowatch.CowatchFixtures.videos;
import static com.yris.admin.cowatch.CowatchTmdbCollectIT.assertFails;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yris.admin.audit.service.AuditRecorder;
import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatch.CowatchFixtures.OurAnime;
import com.yris.admin.cowatch.dto.interdomain.command.ChangePublicationCommand;
import com.yris.admin.cowatch.dto.interdomain.command.DeleteCowatchTitleCommand;
import com.yris.admin.cowatch.dto.interdomain.command.RefreshTmdbCommand;
import com.yris.admin.cowatch.dto.interdomain.command.UpdateRuntimeCommand;
import com.yris.admin.cowatch.dto.interdomain.query.CowatchHistoryQuery;
import com.yris.admin.cowatch.dto.interdomain.result.CowatchHistoryPageResult;
import com.yris.admin.cowatch.exception.CowatchException;
import com.yris.admin.cowatch.service.TmdbTvClient.ShowEpisode;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.search.Search;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import tools.jackson.databind.node.BooleanNode;
import tools.jackson.databind.node.IntNode;

/** 변경 이력 — 모든 쓰기 경로가 커밋 뒤 한 줄을 남기는가, 무엇을 싣는가, 어떻게 읽히는가(SPEC §4 케이스 141~151·142b·160·161). */
@ExtendWith(OutputCaptureExtension.class)
class CowatchHistoryIT extends CowatchIntegrationTest {

  private static final String NETFLIX_TITLE_MARKER = "넷플릭스표지ZQX";

  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  private RequestMappingHandlerMapping handlerMapping;

  @Autowired private MeterRegistry meterRegistry;

  @Test
  @DisplayName(
      "케이스 141·146 — /v1/cowatch-titles/**의 GET 아닌 매핑 36개(TVING·쿠팡플레이 7개씩), 미리보기 셋을 뺀 33개가"
          + " 성공마다 이력 +1·action 일치·수행자는 세션")
  void everyWritePathRecordsOnce() throws Exception {
    Set<String> writeMappings = new TreeSet<>();
    for (Map.Entry<RequestMappingInfo, HandlerMethod> entry :
        handlerMapping.getHandlerMethods().entrySet()) {
      for (String pattern : entry.getKey().getPathPatternsCondition().getPatternValues()) {
        if (!pattern.startsWith("/v1/cowatch-titles")) {
          continue;
        }
        entry.getKey().getMethodsCondition().getMethods().stream()
            .filter(method -> !method.name().equals("GET"))
            .forEach(method -> writeMappings.add(method.name() + " " + pattern));
      }
    }
    assertThat(writeMappings).as("쓰기 매핑이 늘거나 줄면 이 표를 함께 고친다").hasSize(36);

    fixtures.stubShow(frierenShow(38));
    fixtures.stubGroup(CowatchFixtures.frierenGroup(CowatchFixtures.SEASONS));
    String collected = netflix(FRIEREN_NETFLIX, NETFLIX_TITLE_MARKER, videos(1, 37)).toString();
    given(imageStore.put(any(), any(), any()))
        .willAnswer(invocation -> invocation.getArgument(0) + ".0123456789abcdef.img");
    OurAnime anime = fixtures.insertAnime(38);
    Map<String, String> performed = new LinkedHashMap<>();

    MvcTestResult created =
        expectAudit(
            performed,
            "POST /v1/cowatch-titles",
            "cowatch_title.create",
            () ->
                json(
                    HttpMethod.POST,
                    "/v1/cowatch-titles",
                    "{\"tmdbId\": 209867, \"actorName\": \"intruder\"}"));
    long titleId = resultTitleId(created.getResponse().getContentAsString());
    String base = "/v1/cowatch-titles/" + titleId;
    long first = fixtures.episodeId(titleId, 1);
    long last = fixtures.episodeId(titleId, 38);

    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/tmdb-refresh",
        "cowatch_title.tmdb_refresh",
        () -> json(HttpMethod.POST, base + "/tmdb-refresh", null));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/runtime",
        "cowatch_title.runtime_update",
        () ->
            json(
                HttpMethod.PUT,
                base + "/episodes/" + first + "/runtime",
                "{\"runtimeSec\": 1700}"));
    expectNoAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/netflix-previews",
        () ->
            json(
                HttpMethod.POST,
                base + "/netflix-previews",
                "{\"collected\": %s, \"extensionVersion\": \"0.1.0\"}".formatted(collected)));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/netflix-titles",
        "cowatch_title.netflix_attach",
        () ->
            json(
                HttpMethod.POST,
                base + "/netflix-titles",
                "{\"collected\": %s, \"foundBy\": \"WIKIDATA\", \"extensionVersion\": \"0.1.0\"}"
                    .formatted(collected)));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/netflix-refresh",
        "cowatch_title.netflix_refresh",
        () ->
            json(
                HttpMethod.POST,
                base + "/netflix-refresh",
                "{\"collected\": [%s], \"manualChecks\": [], \"extensionVersion\": \"0.1.0\"}"
                    .formatted(collected)));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/netflix-refresh-failures",
        "cowatch_title.netflix_refresh",
        () ->
            json(
                HttpMethod.POST,
                base + "/netflix-refresh-failures",
                "{\"code\": \"netflix-unavailable\", \"reason\": null, \"netflixTitleId\": 81726714,"
                    + " \"extensionVersion\": \"0.1.0\"}"));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/netflix-link",
        "cowatch_title.link_set",
        () ->
            json(
                HttpMethod.PUT,
                base + "/episodes/" + last + "/netflix-link",
                "{\"netflixVideoId\": 81700099, \"ownerNetflixTitleId\": 81726714,"
                    + " \"extensionVersion\": \"0.1.0\"}"));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/netflix-link",
        "cowatch_title.link_clear",
        () -> json(HttpMethod.DELETE, base + "/episodes/" + last + "/netflix-link", null));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/episode-links",
        "cowatch_title.episode_links_update",
        () ->
            json(
                HttpMethod.PUT,
                base + "/episode-links",
                "{\"animeId\": %d, \"links\": [{\"cowatchEpisodeId\": %d, \"episodeId\": %d}]}"
                    .formatted(anime.animeId(), first, anime.episode(1))));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/tmdb-episode-group",
        "cowatch_title.episode_group_update",
        () ->
            json(
                HttpMethod.PUT,
                base + "/tmdb-episode-group",
                "{\"groupId\": \"%s\"}".formatted(CowatchFixtures.SEASONS)));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/number",
        "cowatch_title.episode_number_update",
        () ->
            json(
                HttpMethod.PUT,
                base + "/episodes/" + first + "/number",
                "{\"seasonNumber\": 5, \"episodeNumber\": 1}"));
    MvcTestResult added =
        expectAudit(
            performed,
            "POST /v1/cowatch-titles/{cowatchTitleId}/episodes",
            "cowatch_title.episode_add",
            () ->
                json(
                    HttpMethod.POST,
                    base + "/episodes",
                    "{\"seasonNumber\": 6, \"episodeNumber\": 1, \"runtimeSec\": 1500}"));
    long addedId =
        Long.parseLong(
            added
                .getResponse()
                .getContentAsString()
                .replaceAll("(?s).*\"cowatchEpisodeId\":(\\d+)}$", "$1"));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}",
        "cowatch_title.episode_delete",
        () -> json(HttpMethod.DELETE, base + "/episodes/" + addedId, null));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/cover",
        "cowatch_title.cover_upload",
        () ->
            mvc.perform(
                MockMvcRequestBuilders.multipart(base + "/cover")
                    .file(new MockMultipartFile("file", "cover.png", "image/png", png()))
                    .session(session())));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/cover",
        "cowatch_title.cover_delete",
        () -> json(HttpMethod.DELETE, base + "/cover", null));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/banner",
        "cowatch_title.banner_upload",
        () ->
            mvc.perform(
                MockMvcRequestBuilders.multipart(base + "/banner")
                    .file(new MockMultipartFile("file", "banner.png", "image/png", png()))
                    .session(session())));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/banner",
        "cowatch_title.banner_delete",
        () -> json(HttpMethod.DELETE, base + "/banner", null));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/publication",
        "cowatch_title.publish",
        () -> json(HttpMethod.PUT, base + "/publication", "{\"published\": true}"));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/publication",
        "cowatch_title.unpublish",
        () -> json(HttpMethod.PUT, base + "/publication", "{\"published\": false}"));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/auto-refresh",
        "cowatch_title.auto_refresh_on",
        () -> json(HttpMethod.PUT, base + "/auto-refresh", "{\"autoRefresh\": true}"));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/auto-refresh",
        "cowatch_title.auto_refresh_off",
        () -> json(HttpMethod.PUT, base + "/auto-refresh", "{\"autoRefresh\": false}"));
    String tving =
        """
        {"tvingTitleId": "P001336142", "bundleCode": null, "seasonNo": 1, "title": null,
         "episodes": [{"videoId": "E003278306", "number": 1, "title": null, "runtimeSec": 1446,
                       "openingSec": [0, 11], "recapSec": null}]}
        """;
    String tvingTitles =
        "{\"titles\": [{\"collected\": %s, \"version\": \"SUB\", \"startCowatchEpisodeId\": null}],"
                .formatted(tving)
            + " \"extensionVersion\": \"0.4.0\"}";
    expectNoAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/tving-previews",
        () -> json(HttpMethod.POST, base + "/tving-previews", tvingTitles));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/tving-titles",
        "cowatch_title.tving_attach",
        () -> json(HttpMethod.POST, base + "/tving-titles", tvingTitles));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/tving-refresh",
        "cowatch_title.tving_refresh",
        () ->
            json(
                HttpMethod.POST,
                base + "/tving-refresh",
                "{\"collected\": [%s], \"extensionVersion\": \"0.4.0\"}".formatted(tving)));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/tving-refresh-failures",
        "cowatch_title.tving_refresh",
        () ->
            json(
                HttpMethod.POST,
                base + "/tving-refresh-failures",
                "{\"code\": \"tving-unavailable\", \"reason\": null, \"tvingTitleId\": \"P001336142\","
                    + " \"extensionVersion\": \"0.4.0\"}"));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/tving-link",
        "cowatch_title.link_set",
        () ->
            json(
                HttpMethod.PUT,
                base + "/episodes/" + last + "/tving-link",
                "{\"videoId\": \"E009999999\", \"ownerTvingTitleId\": \"P001336142\","
                    + " \"runtimeSec\": 1440, \"openingSec\": null, \"recapSec\": null,"
                    + " \"extensionVersion\": \"0.4.0\"}"));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/tving-link",
        "cowatch_title.link_clear",
        () -> json(HttpMethod.DELETE, base + "/episodes/" + last + "/tving-link", null));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/tving-titles/{tvingTitleId}",
        "cowatch_title.tving_detach",
        () -> json(HttpMethod.DELETE, base + "/tving-titles/P001336142", null));
    String coupangPlayTitleId = "84b84af0-277f-4e7f-b936-11c5825c005d";
    String coupangPlay =
        """
        {"coupangPlayTitleId": "84b84af0-277f-4e7f-b936-11c5825c005d", "title": null,
         "episodes": [{"videoId": "21d1ec6a-7c50-402e-acda-8bf722bf65af", "season": 2,
                       "number": 1, "title": null, "runtimeSec": 1440}]}
        """;
    String coupangPlayTitles =
        "{\"titles\": [{\"collected\": %s, \"startCowatchEpisodeId\": null}],"
                .formatted(coupangPlay)
            + " \"extensionVersion\": \"0.5.0\"}";
    expectNoAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/coupang-play-previews",
        () -> json(HttpMethod.POST, base + "/coupang-play-previews", coupangPlayTitles));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/coupang-play-titles",
        "cowatch_title.coupang_play_attach",
        () -> json(HttpMethod.POST, base + "/coupang-play-titles", coupangPlayTitles));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/coupang-play-refresh",
        "cowatch_title.coupang_play_refresh",
        () ->
            json(
                HttpMethod.POST,
                base + "/coupang-play-refresh",
                "{\"collected\": [%s], \"extensionVersion\": \"0.5.0\"}".formatted(coupangPlay)));
    expectAudit(
        performed,
        "POST /v1/cowatch-titles/{cowatchTitleId}/coupang-play-refresh-failures",
        "cowatch_title.coupang_play_refresh",
        () ->
            json(
                HttpMethod.POST,
                base + "/coupang-play-refresh-failures",
                "{\"code\": \"coupang-play-unavailable\", \"reason\": null, \"coupangPlayTitleId\": \""
                    + coupangPlayTitleId
                    + "\", \"extensionVersion\": \"0.5.0\"}"));
    expectAudit(
        performed,
        "PUT /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/coupang-play-link",
        "cowatch_title.link_set",
        () ->
            json(
                HttpMethod.PUT,
                base + "/episodes/" + last + "/coupang-play-link",
                "{\"videoId\": \"21d1ec6a-7c50-402e-acda-8bf722bf65b0\", \"ownerCoupangPlayTitleId\": \""
                    + coupangPlayTitleId
                    + "\", \"runtimeSec\": 1440, \"extensionVersion\": \"0.5.0\"}"));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/episodes/{cowatchEpisodeId}/coupang-play-link",
        "cowatch_title.link_clear",
        () -> json(HttpMethod.DELETE, base + "/episodes/" + last + "/coupang-play-link", null));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/coupang-play-titles/{coupangPlayTitleId}",
        "cowatch_title.coupang_play_detach",
        () -> json(HttpMethod.DELETE, base + "/coupang-play-titles/" + coupangPlayTitleId, null));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}/netflix-titles/{netflixTitleId}",
        "cowatch_title.netflix_detach",
        () -> json(HttpMethod.DELETE, base + "/netflix-titles/81726714", null));
    expectAudit(
        performed,
        "DELETE /v1/cowatch-titles/{cowatchTitleId}",
        "cowatch_title.delete",
        () -> json(HttpMethod.DELETE, base, null));

    assertThat(performed.keySet()).containsExactlyInAnyOrderElementsOf(writeMappings);
    assertThat(
            adminDb
                .sql("SELECT DISTINCT actor_name FROM admin_audit_log")
                .query(String.class)
                .list())
        .as("케이스 146 — 본문의 다른 이름이 아니라 세션 계정")
        .containsExactly(ACTOR);
  }

  @Test
  @DisplayName("케이스 142·142b·160 — detail은 §3.7 칸과 확장 출처를 싣고, 넷플릭스 제목은 DB·이력·로그·거부 detail 어디에도 없다")
  void recordsDetailWithoutNetflixTitles(CapturedOutput output) throws Exception {
    long titleId = fixtures.createTitle(frierenShow(3));
    fixtures.attach(
        titleId, netflix(FRIEREN_NETFLIX, NETFLIX_TITLE_MARKER, videos(1, 3)), "WIKIDATA");
    fixtures.refresh(
        titleId,
        collected(netflix(FRIEREN_NETFLIX, NETFLIX_TITLE_MARKER, videos(1, 3))),
        manualChecks());
    fixtures.setLink(titleId, 1, video(1), null);
    fixtures.reportFailure(titleId, "netflix-changed", null, FRIEREN_NETFLIX);
    titleService.updateRuntime(
        new UpdateRuntimeCommand(
            titleId, fixtures.episodeId(titleId, 2), IntNode.valueOf(1_700), ACTOR));
    titleService.changePublication(new ChangePublicationCommand(titleId, BooleanNode.TRUE, ACTOR));
    titleService.changePublication(new ChangePublicationCommand(titleId, BooleanNode.FALSE, ACTOR));
    MvcTestResult rejected =
        json(
            HttpMethod.POST,
            "/v1/cowatch-titles/" + titleId + "/netflix-previews",
            "{\"collected\": %s, \"extensionVersion\": \"0.1.0\"}"
                .formatted(
                    netflix(FRIEREN_NETFLIX, NETFLIX_TITLE_MARKER.repeat(60), videos(1, 3))));
    titleService.delete(new DeleteCowatchTitleCommand(titleId, ACTOR));

    Map<String, String> details = new LinkedHashMap<>();
    adminDb
        .sql(
            "SELECT action, detail::text AS detail FROM admin_audit_log"
                + " WHERE detail->>'outcome' IS DISTINCT FROM 'FAILED' ORDER BY id")
        .query(
            (rs, row) -> Map.entry(rs.getString("action"), String.valueOf(rs.getString("detail"))))
        .list()
        .forEach(entry -> details.put(entry.getKey(), entry.getValue()));

    assertThat(details.get("cowatch_title.netflix_attach"))
        .contains(
            "\"foundBy\": \"WIKIDATA\"",
            "\"titleMismatch\": true",
            "\"linked\": 3",
            "\"netflixTitleId\": 81726714");
    assertThat(details.get("cowatch_title.netflix_refresh"))
        .contains("\"linked\": 0", "\"gone\": []");
    assertThat(details.get("cowatch_title.runtime_update")).contains("\"cumulativeNumber\": 2");
    assertThat(details.get("cowatch_title.publish")).contains("\"unselectableCount\": 0");
    assertThat(details.get("cowatch_title.unpublish")).isEqualTo("null");
    assertThat(details.get("cowatch_title.delete"))
        .contains("\"episodeCount\": 3", "\"linkCount\": 3", "\"linkedCount\": 0");
    for (String action :
        List.of(
            "cowatch_title.netflix_attach",
            "cowatch_title.netflix_refresh",
            "cowatch_title.link_set")) {
      assertThat(details.get(action))
          .as("케이스 142b — %s", action)
          .contains("\"collector\": \"EXTENSION\"", "\"extensionVersion\": \"0.1.0\"");
    }
    assertThat(
            adminDb
                .sql("SELECT detail::text FROM admin_audit_log WHERE detail->>'outcome' = 'FAILED'")
                .query(String.class)
                .single())
        .as("케이스 142b — #23 실패 줄")
        .contains("\"collector\": \"EXTENSION\"", "\"extensionVersion\": \"0.1.0\"");
    assertThat(details.get("cowatch_title.create")).doesNotContain("collector");
    assertThat(details.get("cowatch_title.runtime_update")).doesNotContain("collector");

    assertThat(rejected).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(rejected.getResponse().getContentAsString()).doesNotContain(NETFLIX_TITLE_MARKER);
    assertThat(String.join(" ", details.values())).doesNotContain(NETFLIX_TITLE_MARKER);
    assertThat(
            cowatchDb
                .sql(
                    """
                    SELECT count(*) FROM cowatch_title
                     WHERE concat_ws(' ', title_ko, title_en, last_error_message) LIKE '%' || :marker || '%'
                    """)
                .param("marker", NETFLIX_TITLE_MARKER)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(
            cowatchDb
                .sql(
                    "SELECT count(*) FROM cowatch_episode"
                        + " WHERE concat_ws(' ', title_ko, title_en) LIKE '%' || :marker || '%'")
                .param("marker", NETFLIX_TITLE_MARKER)
                .query(Long.class)
                .single())
        .isZero();
    assertThat(output.getAll()).doesNotContain(NETFLIX_TITLE_MARKER);
  }

  @Test
  @DisplayName("케이스 143 — 다시 받기 실패·#23은 같은 action + outcome FAILED·stage·code")
  void recordsFailureLines() {
    long titleId = fixtures.linkedFrieren();
    given(tmdbTvClient.fetchShow(anyLong(), any()))
        .willThrow(CowatchException.tmdbUnavailable("TMDB down"));

    assertFails(
        () -> collectService.tmdbRefresh(new RefreshTmdbCommand(titleId, ACTOR)),
        ErrorCode.TMDB_UNAVAILABLE);
    fixtures.reportFailure(titleId, "netflix-changed", null, FRIEREN_NETFLIX);

    List<Map<String, Object>> failures =
        adminDb
            .sql(
                "SELECT action, detail::text AS detail FROM admin_audit_log"
                    + " WHERE detail->>'outcome' = 'FAILED' ORDER BY id")
            .query()
            .listOfRows();
    assertThat(failures)
        .extracting(row -> row.get("action"))
        .containsExactly("cowatch_title.tmdb_refresh", "cowatch_title.netflix_refresh");
    assertThat(String.valueOf(failures.get(0).get("detail")))
        .contains("\"stage\": \"TMDB\"", "\"code\": \"tmdb-unavailable\"")
        .doesNotContain("collector");
    assertThat(String.valueOf(failures.get(1).get("detail")))
        .contains(
            "\"stage\": \"NETFLIX\"",
            "\"code\": \"netflix-changed\"",
            "\"netflixTitleId\": 81726714");
  }

  @Test
  @DisplayName("케이스 144 — 400·404·409·직접 넣기 422는 이력이 없다")
  void skipsRejections() {
    long titleId = fixtures.defaultFrieren();
    long before = auditCount();

    assertFails(
        () ->
            titleService.updateRuntime(
                new UpdateRuntimeCommand(
                    titleId, fixtures.episodeId(titleId, 1), IntNode.valueOf(0), ACTOR)),
        ErrorCode.INVALID_REQUEST);
    assertFails(
        () ->
            titleService.updateRuntime(
                new UpdateRuntimeCommand(titleId, 999_999L, IntNode.valueOf(10), ACTOR)),
        ErrorCode.COWATCH_EPISODE_NOT_FOUND);
    assertFails(
        () ->
            fixtures.attach(
                titleId, netflix(FRIEREN_NETFLIX, "장송의 프리렌", videos(1, 38)), "WIKIDATA"),
        ErrorCode.NETFLIX_TITLE_ALREADY_ATTACHED);
    assertFails(
        () -> fixtures.setLink(titleId, 26, video(26), 81_947_352L),
        ErrorCode.NETFLIX_INPUT_REJECTED);

    assertThat(auditCount()).isEqualTo(before);
  }

  @Test
  @DisplayName("케이스 145 — 기록이 실패해도 조작 200·데이터 유지, ERROR 로그, yris.audit.record.failed +1")
  void isolatesAuditFailure() {
    long titleId = fixtures.createTitle(frierenShow(2));
    double before = failedCount();
    willThrow(new DataAccessResourceFailureException("admin DB 순단"))
        .given(auditLogWriter)
        .write(any());
    Logger recorderLogger = (Logger) LoggerFactory.getLogger(AuditRecorder.class);
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    logs.start();
    recorderLogger.addAppender(logs);
    try {
      titleService.updateRuntime(
          new UpdateRuntimeCommand(
              titleId, fixtures.episodeId(titleId, 1), IntNode.valueOf(1_700), ACTOR));
    } finally {
      recorderLogger.detachAppender(logs);
    }

    assertThat(fixtures.episodeRow(titleId, 1).get("runtime_sec")).isEqualTo(1_700);
    assertThat(logs.list).anySatisfy(event -> assertThat(event.getLevel()).isEqualTo(Level.ERROR));
    assertThat(failedCount()).isEqualTo(before + 1);
  }

  @Test
  @DisplayName(
      "케이스 147 — 최신순, titleId·action 거르기, 범위 밖 200, 지운 작품 줄 보임, 큐레이션 줄 없음, 첫 저장 실패 줄은 titleId로 안 잡힘")
  void readsHistory() {
    long titleA = fixtures.createTitle(frierenShow(2));
    long titleB = fixtures.createTitle(CowatchFixtures.show(1L, "B", episodes(2)));
    titleService.updateRuntime(
        new UpdateRuntimeCommand(
            titleA, fixtures.episodeId(titleA, 1), IntNode.valueOf(1_700), ACTOR));
    titleService.delete(new DeleteCowatchTitleCommand(titleB, ACTOR));
    given(tmdbTvClient.fetchShow(eq(999L), any()))
        .willThrow(CowatchException.tmdbUnavailable("down"));
    assertFails(
        () ->
            collectService.create(
                new com.yris.admin.cowatch.dto.interdomain.command.CreateCowatchTitleCommand(
                    IntNode.valueOf(999), null, ACTOR)),
        ErrorCode.TMDB_UNAVAILABLE);
    adminDb
        .sql(
            """
            INSERT INTO admin_audit_log (actor_name, action, target_type, target_id, target_label)
            VALUES ('admin-example', 'section.create', 'curation_section', 1, '입문용')
            """)
        .update();

    CowatchHistoryPageResult all = history(null, null, null, null);
    assertThat(all.totalCount()).isEqualTo(5);
    assertThat(all.items())
        .extracting(CowatchHistoryPageResult.Item::action)
        .doesNotContain("section.create");
    assertThat(all.items().getFirst().action()).isEqualTo("cowatch_title.create");
    assertThat(all.items().getFirst().cowatchTitleId()).isNull();
    assertThat(all.items())
        .extracting(CowatchHistoryPageResult.Item::id)
        .isSortedAccordingTo(java.util.Comparator.reverseOrder());

    assertThat(history(String.valueOf(titleA), null, null, null).items())
        .extracting(CowatchHistoryPageResult.Item::action)
        .containsExactly("cowatch_title.runtime_update", "cowatch_title.create");
    assertThat(history(String.valueOf(titleB), null, null, null).items())
        .extracting(CowatchHistoryPageResult.Item::action)
        .containsExactly("cowatch_title.delete", "cowatch_title.create");
    assertThat(history(null, "cowatch_title.delete", null, null).totalCount()).isEqualTo(1);
    CowatchHistoryPageResult outOfRange = history(null, null, "9", "20");
    assertThat(outOfRange.items()).isEmpty();
    assertThat(outOfRange.totalCount()).isEqualTo(5);
    assertFails(() -> history(null, "typo", null, null), ErrorCode.INVALID_QUERY);
    assertFails(() -> history("abc", null, null, null), ErrorCode.INVALID_QUERY);
  }

  @Test
  @DisplayName("케이스 151 — admin_audit_log_target_idx가 실재한다")
  void hasTargetIndex() {
    assertThat(
            adminDb
                .sql(
                    "SELECT indexdef FROM pg_indexes WHERE indexname = 'admin_audit_log_target_idx'")
                .query(String.class)
                .single())
        .contains("target_type", "target_id", "created_at DESC");
  }

  @Test
  @DisplayName("케이스 161 — 1,000화 병합이 한 트랜잭션에서 끝난다(소요는 로그만, 임계 없음)")
  void mergesThousandEpisodes() {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= 1_000; n++) {
      episodes.add(CowatchFixtures.episode(1, n, LocalDate.of(2000, 1, 1).plusDays(n), 24));
    }
    long started = System.nanoTime();
    long titleId = fixtures.createTitle(CowatchFixtures.show(37_854L, "원피스", episodes));
    fixtures.attach(
        titleId, netflix(80_107_103L, "원피스", CowatchFixtures.videos(1, 1_000)), "MANUAL");
    fixtures.refresh(
        titleId,
        collected(netflix(80_107_103L, "원피스", CowatchFixtures.videos(1, 1_000))),
        manualChecks());
    LoggerFactory.getLogger(CowatchHistoryIT.class)
        .info(
            "1,000화 추가·끼우기·다시 수집 소요 {}ms",
            Duration.ofNanos(System.nanoTime() - started).toMillis());

    assertThat(
            fixtures.count(
                "SELECT count(*) FROM cowatch_episode WHERE netflix_video_id IS NOT NULL",
                Map.of()))
        .isEqualTo(1_000);
  }

  // ─────────────────────────── 헬퍼 ───────────────────────────

  private MvcTestResult expectAudit(
      Map<String, String> performed,
      String mapping,
      String action,
      java.util.function.Supplier<MvcTestResult> request) {
    long before = auditCountAll();
    MvcTestResult result = request.get();
    assertThat(result).as(mapping).hasStatusOk();
    assertThat(auditCountAll()).as(mapping).isEqualTo(before + 1);
    assertThat(
            adminDb
                .sql("SELECT action FROM admin_audit_log ORDER BY id DESC LIMIT 1")
                .query(String.class)
                .single())
        .as(mapping)
        .isEqualTo(action);
    performed.put(mapping, action);
    return result;
  }

  private void expectNoAudit(
      Map<String, String> performed,
      String mapping,
      java.util.function.Supplier<MvcTestResult> request) {
    long before = auditCountAll();
    assertThat(request.get()).as(mapping).hasStatusOk();
    assertThat(auditCountAll()).as(mapping).isEqualTo(before);
    performed.put(mapping, "(none)");
  }

  private long auditCountAll() {
    return adminDb.sql("SELECT count(*) FROM admin_audit_log").query(Long.class).single();
  }

  private MvcTestResult json(HttpMethod method, String uri, String body) {
    var request = mvc.method(method).uri(uri).session(session());
    if (body != null) {
      request = request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
    return request.exchange();
  }

  private static long resultTitleId(String body) {
    java.util.regex.Matcher matcher =
        java.util.regex.Pattern.compile("\"cowatchTitleId\":(\\d+)").matcher(body);
    assertThat(matcher.find()).isTrue();
    return Long.parseLong(matcher.group(1));
  }

  private double failedCount() {
    return Search.in(meterRegistry)
        .name(AuditRecorder.FAILURE_METER)
        .tag("target_type", "cowatch_title")
        .counters()
        .stream()
        .mapToDouble(counter -> counter.count())
        .sum();
  }

  private CowatchHistoryPageResult history(
      String titleId, String action, String page, String size) {
    return historyService.page(new CowatchHistoryQuery(titleId, action, page, size));
  }

  private static byte[] png() {
    byte[] bytes = new byte[64];
    byte[] header = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    System.arraycopy(header, 0, bytes, 0, header.length);
    return bytes;
  }

  private static List<ShowEpisode> episodes(int count) {
    List<ShowEpisode> episodes = new ArrayList<>();
    for (int n = 1; n <= count; n++) {
      episodes.add(CowatchFixtures.episode(1, n, LocalDate.of(2024, 1, 1).plusWeeks(n - 1), 24));
    }
    return episodes;
  }
}
