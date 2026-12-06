package com.yris.admin.overview.controller.external;

import static com.yris.admin.testsupport.AdminSessionTestSupport.authenticatedSession;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import com.yris.admin.overview.dto.interdomain.query.PendingCommandQuery;
import com.yris.admin.overview.dto.interdomain.result.AnimeProgressResult;
import com.yris.admin.overview.dto.interdomain.result.BlockingSignalsResult;
import com.yris.admin.overview.dto.interdomain.result.JobHistoryResult;
import com.yris.admin.overview.dto.interdomain.result.PendingCommandsResult;
import com.yris.admin.overview.dto.interdomain.result.RegistrationSettingsResult;
import com.yris.admin.overview.service.AnimeOverviewService;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.ObjectMapper;

/**
 * 개요 탭 조회 다섯의 HTTP 경계 — <strong>계약 필드 이름이 그대로 나가는가</strong>.
 *
 * <p>service를 목으로 세운다. 여기서 보는 것은 조립이 아니라 그 결과가 계약이 정한 이름·형태로 직렬화되는가이고, 조립 자체는 통합 테스트가 실제 계약 뷰 위에서
 * 본다. «없음»이 {@code null}로 나가는 것도 이 경계의 일이다 — 0이나 빈 객체로 접히면 화면이 값을 지어낸다.
 */
@WebMvcTest(AnimeOverviewController.class)
@Import(AdminSessionTestSupport.class)
class AnimeOverviewControllerTest {

  private static final long ANIME_ID = 41L;

  @Autowired private MockMvcTester mvc;

  @MockitoBean private AnimeOverviewService animeOverviewService;

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Nested
  @DisplayName("히어로")
  class Progress {

    @Test
    @DisplayName("표시명·진행·최근 실행이 계약 필드 이름으로 실린다")
    void serializesHeroWithContractFieldNames() {
      given(animeOverviewService.progress(ANIME_ID))
          .willReturn(
              new AnimeProgressResult(
                  "체인소 맨",
                  7,
                  5,
                  new AnimeProgressResult.LatestJob(
                      "incremental", "succeeded", "https://langfuse.example/trace/tr-1")));

      assertThat(get("/progress"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"displayTitle": "체인소 맨", "jobCount": 7, "progressedThrough": 5,
               "latestJob": {"jobType": "incremental", "status": "succeeded",
                             "traceUrl": "https://langfuse.example/trace/tr-1"}}
              """);
    }

    @Test
    @DisplayName("실행 이력이 없으면 최근 실행·진행이 null로 나간다")
    void serializesTitleOnlyWithoutHistory() {
      given(animeOverviewService.progress(ANIME_ID))
          .willReturn(new AnimeProgressResult("체인소 맨", 0, null, null));

      assertThat(get("/progress"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"displayTitle": "체인소 맨", "jobCount": 0,
               "progressedThrough": null, "latestJob": null}
              """);
    }
  }

  @Nested
  @DisplayName("등록 설정 카드")
  class Registration {

    @Test
    @DisplayName("등록 표면 전체가 계약 필드 이름으로 실린다")
    void serializesSettingsWithContractFieldNames() {
      given(animeOverviewService.registration(ANIME_ID))
          .willReturn(
              new RegistrationSettingsResult(
                  "https://namu.wiki/w/체인소맨",
                  new RegistrationSettingsResult.SourceToggles(true, false),
                  List.of(
                      new RegistrationSettingsResult.AnilistMediaId(1, 127230),
                      new RegistrationSettingsResult.AnilistMediaId(2, 156415)),
                  114410L,
                  List.of("summary", "relationship"),
                  "youtube",
                  Instant.parse("2026-08-20T09:00:00Z"),
                  "admin-example",
                  true,
                  new RegistrationSettingsResult.SubtitleBasis(List.of(101, 106), 121)));

      assertThat(get("/registration"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"wikiEntrypoint": "https://namu.wiki/w/체인소맨",
               "sourceToggles": {"subs": true, "anilistImage": false},
               "anilistMediaIds": [{"season": 1, "mediaId": 127230},
                                   {"season": 2, "mediaId": 156415}],
               "tmdbSeriesId": 114410, "blockSelection": ["summary", "relationship"],
               "musicSource": "youtube",
               "withdrawnAt": "2026-08-20T09:00:00Z", "withdrawnBy": "admin-example",
               "useSubtitle": true, "subtitleBasis": {"ordinals": [101, 106], "fromOrdinal": 121}}
              """);
    }

    @Test
    @DisplayName("미설정 항목과 미철회 스탬프는 null로 나간다")
    void serializesAbsentValuesAsNull() {
      given(animeOverviewService.registration(ANIME_ID))
          .willReturn(
              new RegistrationSettingsResult(
                  "https://namu.wiki/w/체인소맨",
                  null,
                  null,
                  null,
                  null,
                  null,
                  null,
                  null,
                  false,
                  new RegistrationSettingsResult.SubtitleBasis(List.of(), null)));

      assertThat(get("/registration"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"wikiEntrypoint": "https://namu.wiki/w/체인소맨", "sourceToggles": null,
               "anilistMediaIds": null, "tmdbSeriesId": null, "blockSelection": null,
               "musicSource": null, "withdrawnAt": null, "withdrawnBy": null,
               "useSubtitle": false, "subtitleBasis": {"ordinals": [], "fromOrdinal": null}}
              """);
    }
  }

  @Nested
  @DisplayName("차단 배너")
  class BlockingSignals {

    @Test
    @DisplayName("두 건수가 계약 필드 이름으로 실린다")
    void serializesTwoCounts() {
      given(animeOverviewService.blockingSignals(ANIME_ID))
          .willReturn(new BlockingSignalsResult(21, 3));

      assertThat(get("/blocking-signals"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"subtitleMappingUnresolvedCount": 21, "subtitleAbsenceUnconfirmedCount": 3}
              """);
    }
  }

  @Nested
  @DisplayName("미소화 명령 카드")
  class PendingCommands {

    @Test
    @DisplayName("행과 발주 잠금 판정이 계약 필드 이름으로 실린다")
    void serializesRowsWithContractFieldNames() {
      UUID commandId = UUID.fromString("1b4e28ba-2fa1-11d2-883f-0016d3cca427");
      given(animeOverviewService.pendingCommands(new PendingCommandQuery(ANIME_ID, null)))
          .willReturn(
              new PendingCommandsResult(
                  List.of(
                      new PendingCommandsResult.Item(
                          commandId,
                          "block_regen",
                          "12화 · KO · 인물 관계도",
                          Instant.parse("2026-08-21T04:00:00Z"),
                          "admin-example",
                          null,
                          null),
                      new PendingCommandsResult.Item(
                          commandId,
                          "delta_correct",
                          "7화 · EN · 인물 관계도 · 41:character:eren · 항목 삭제",
                          Instant.parse("2026-08-21T03:00:00Z"),
                          "admin-other",
                          new PendingCommandsResult.SourceFact(
                              "character-graph",
                              "41:character:eren",
                              7,
                              "characters.0.relations.1",
                              "a".repeat(64),
                              "remove",
                              "item"),
                          new PendingCommandsResult.DigestFailure(
                              "CorrectionItemStale", Instant.parse("2026-08-21T05:00:00Z")))),
                  true));

      assertThat(get("/pending-commands"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"commandId": "1b4e28ba-2fa1-11d2-883f-0016d3cca427",
                          "commandType": "block_regen", "targetLabel": "12화 · KO · 인물 관계도",
                          "createdAt": "2026-08-21T04:00:00Z", "actorName": "admin-example",
                          "sourceFact": null, "digestFailure": null},
                         {"commandType": "delta_correct", "actorName": "admin-other",
                          "sourceFact": {"blockType": "character-graph", "foldKey": "41:character:eren",
                                         "episodeOrdinal": 7, "factPath": "characters.0.relations.1",
                                         "itemDigest": "%s", "action": "remove", "scope": "item"},
                          "digestFailure": {"kind": "CorrectionItemStale",
                                            "failedAt": "2026-08-21T05:00:00Z"}}],
               "hasActiveJob": true}
              """
                  .formatted("a".repeat(64)));
    }

    /** «생략 = 좁히지 않음» 계약 — 파라미터 부재가 형식 오류가 아니라 null 질의로 내려가야 한다. */
    @Test
    @DisplayName("viewKey는 있으면 그대로, 생략하면 null로 질의에 실린다")
    void passesViewKeyThroughToQuery() {
      given(
              animeOverviewService.pendingCommands(
                  new PendingCommandQuery(ANIME_ID, "41:12:ko:relationship")))
          .willReturn(new PendingCommandsResult(List.of(), false));

      assertThat(
              mvc.get()
                  .uri(
                      "/v1/anime/{animeId}/pending-commands?viewKey={viewKey}",
                      ANIME_ID,
                      "41:12:ko:relationship")
                  .session(authenticatedSession())
                  .exchange())
          .hasStatusOk();

      ArgumentCaptor<PendingCommandQuery> captor =
          ArgumentCaptor.forClass(PendingCommandQuery.class);
      then(animeOverviewService).should().pendingCommands(captor.capture());
      assertThat(captor.getValue().viewKey()).isEqualTo("41:12:ko:relationship");
    }
  }

  @Nested
  @DisplayName("실행 이력")
  class Jobs {

    @Test
    @DisplayName("잡 한 행의 전 항목이 계약 필드 이름으로 실린다 — stageStates는 가공 없이 나간다")
    void serializesJobRowWithContractFieldNames() {
      UUID jobId = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
      given(animeOverviewService.jobs(ANIME_ID))
          .willReturn(
              new JobHistoryResult(
                  List.of(
                      new JobHistoryResult.Item(
                          jobId,
                          "incremental",
                          "canceled",
                          objectMapper.readTree("{\"collect\": {\"status\": \"succeeded\"}}"),
                          null,
                          new JobHistoryResult.EpisodeRange(6, 15),
                          false,
                          new JobHistoryResult.EpisodeRange(6, 12),
                          false,
                          "https://langfuse.example/trace/tr-2",
                          Instant.parse("2026-08-21T05:00:00Z"),
                          Instant.parse("2026-08-21T05:10:00Z"),
                          "admin-example"))));

      assertThat(get("/jobs"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"jobId": "6ba7b810-9dad-11d1-80b4-00c04fd430c8",
                          "jobType": "incremental", "status": "canceled",
                          "stageStates": {"collect": {"status": "succeeded"}},
                          "failureReason": null,
                          "requestedRange": {"start": 6, "end": 15}, "requestedIsEmpty": false,
                          "effectiveRange": {"start": 6, "end": 12}, "effectiveIsEmpty": false,
                          "traceUrl": "https://langfuse.example/trace/tr-2",
                          "queuedAt": "2026-08-21T05:00:00Z",
                          "cancelRequestedAt": "2026-08-21T05:10:00Z",
                          "cancelRequestedBy": "admin-example"}]}
              """);
    }

    /** 공집합 잡은 구간이 없는 것이지 0-0이 아니다 — 구분이 접히면 화면이 «0화까지»를 그린다. */
    @Test
    @DisplayName("공집합 잡은 구간이 null이고 표식이 참으로 나간다")
    void serializesEmptyRangeJobWithNullRanges() {
      UUID jobId = UUID.fromString("6ba7b810-9dad-11d1-80b4-00c04fd430c8");
      given(animeOverviewService.jobs(ANIME_ID))
          .willReturn(
              new JobHistoryResult(
                  List.of(
                      new JobHistoryResult.Item(
                          jobId,
                          "incremental",
                          "succeeded",
                          objectMapper.readTree("{}"),
                          null,
                          null,
                          true,
                          null,
                          null,
                          null,
                          Instant.parse("2026-08-21T05:00:00Z"),
                          null,
                          null))));

      assertThat(get("/jobs"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"items": [{"requestedRange": null, "requestedIsEmpty": true,
                          "effectiveRange": null, "effectiveIsEmpty": null,
                          "traceUrl": null, "cancelRequestedAt": null,
                          "cancelRequestedBy": null}]}
              """);
    }
  }

  private MvcTestResult get(String path) {
    return mvc.get()
        .uri("/v1/anime/{animeId}" + path, ANIME_ID)
        .session(authenticatedSession())
        .exchange();
  }
}
