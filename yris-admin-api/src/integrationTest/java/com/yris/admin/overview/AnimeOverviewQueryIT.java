package com.yris.admin.overview;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.job.GuideGenJobFixtures.JobDetail;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * 개요 탭 조회 다섯을 <strong>실제 계약 뷰 위에서</strong> 돌린다.
 *
 * <p>서비스가 아니라 HTTP로 두드리는 것은 이 슬라이스가 지는 약속에 <strong>응답의 모양</strong>이 포함되기 때문이다 — 필드 이름·중첩 형태·«없음»의
 * 표현이 곧 화면과의 계약이고, 서비스 반환값만 보면 그 계약이 검사되지 않는다.
 *
 * <p>관측 도구 주소를 이 클래스에서만 주입한다. 배포 설정이 비어 있으면 트레이스 링크가 아예 서지 않으므로, 주소가 있을 때 <strong>완성 주소가
 * 나오는지</strong>를 보려면 그 값이 있어야 한다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "admin.observability.langfuse-base-url=https://langfuse.test")
class AnimeOverviewQueryIT {

  private static final long ANIME_ID = 21L;
  private static final long OTHER_ANIME_ID = 22L;
  private static final String LANGFUSE_BASE = "https://langfuse.test";

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    OverviewFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("히어로")
  class Hero {

    /** 케이스 1 — 표시명·진행 총합·이력 건수·최근 실행이 한 응답에 선다. */
    @Test
    @DisplayName("잡 이력이 있으면 진행 축과 최근 실행이 함께 실린다")
    void readsProgressWithLatestJob() {
      registerWithTitle();
      insertJob("succeeded", 1, 3, 3, "run-first", at(1));
      insertJob("failed", 4, 6, null, "run-latest", at(2));

      assertThat(get("/v1/anime/%d/progress".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.displayTitle").isEqualTo("원피스");
                assertThat(body).extractingPath("$.jobCount").isEqualTo(2);
                assertThat(body).extractingPath("$.progressedThrough").isEqualTo(3);
                assertThat(body).extractingPath("$.latestJob.jobType").isEqualTo("onboarding");
                assertThat(body).extractingPath("$.latestJob.status").isEqualTo("failed");
                assertThat(body)
                    .extractingPath("$.latestJob.traceUrl")
                    .isEqualTo(LANGFUSE_BASE + "/trace/run-latest");
              });
    }

    /** 케이스 2 — 한 번도 안 돌린 작품은 표시명만 서고 나머지는 비거나 0이다. */
    @Test
    @DisplayName("잡 이력이 없으면 표시명만 서고 나머지는 비거나 0이다")
    void readsTitleOnlyWithoutJobHistory() {
      registerWithTitle();

      assertThat(get("/v1/anime/%d/progress".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.displayTitle").isEqualTo("원피스");
                assertThat(body).extractingPath("$.jobCount").isEqualTo(0);
                assertThat(body).extractingPath("$.progressedThrough").isNull();
                assertThat(body).extractingPath("$.latestJob").isNull();
              });
    }

    /** 케이스 3 — 트레이스가 없는 잡은 링크도 없다. 반쪽 주소를 만들면 눌러도 닿지 않는 링크가 선다. */
    @Test
    @DisplayName("트레이스가 없는 잡이면 링크도 비어 있다")
    void omitsTraceUrlWithoutTraceIdentifier() {
      registerWithTitle();
      insertJob("running", 1, 3, null, null, at(1));

      assertThat(get("/v1/anime/%d/progress".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.latestJob.status").isEqualTo("running");
                assertThat(body).extractingPath("$.latestJob.traceUrl").isNull();
              });
    }

    /** 등록 이력이 없는 작품은 히어로가 그릴 것이 없다 — 목록이 낡았다는 신호다. */
    @Test
    @DisplayName("등록되지 않은 작품은 404 not-found다")
    void rejectsUnregisteredAnime() {
      assertThat(get("/v1/anime/%d/progress".formatted(ANIME_ID)))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }
  }

  @Nested
  @DisplayName("등록 설정")
  class Registration {

    /** 케이스 4 — 진입점·외부 식별자·어댑터·철회 스탬프가 한 응답에 선다. */
    @Test
    @DisplayName("철회된 작품도 설정 값을 그대로 들고 철회 스탬프가 함께 실린다")
    void readsRegistrationSettingsWithWithdrawalStamp() {
      GuideGenJobFixtures.insertRegistrationSettings(
          guideGen(),
          ANIME_ID,
          "onepiece.fandom.com",
          List.of("episode-summary", "timeline"),
          true,
          "{\"subs\": true, \"anilist_image\": false}",
          "[{\"season\": 1, \"media_id\": 21}]",
          37854L,
          "wiki_catalog");

      assertThat(get("/v1/anime/%d/registration".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body)
                    .extractingPath("$.wikiEntrypoint")
                    .isEqualTo("onepiece.fandom.com");
                assertThat(body).extractingPath("$.sourceToggles.subs").isEqualTo(true);
                assertThat(body).extractingPath("$.sourceToggles.anilistImage").isEqualTo(false);
                assertThat(body).extractingPath("$.tmdbSeriesId").isEqualTo(37854);
                assertThat(body).extractingPath("$.musicSource").isEqualTo("wiki_catalog");
                assertThat(body)
                    .extractingPath("$.blockSelection")
                    .asArray()
                    .containsExactly("episode-summary", "timeline");
                assertThat(body).extractingPath("$.withdrawnAt").isNotNull();
                assertThat(body).extractingPath("$.withdrawnBy").isEqualTo("admin-example");
              });
    }

    /** 케이스 5 — 시즌마다 외부 식별자가 갈리는 작품은 원소가 그대로 여럿이다(단일 값으로 접지 않는다). */
    @Test
    @DisplayName("시즌별 외부 식별자 배열이 원소 수 그대로 실린다")
    void keepsSeasonMediaIdArray() {
      GuideGenJobFixtures.insertRegistrationSettings(
          guideGen(),
          ANIME_ID,
          "onepiece.fandom.com",
          List.of("episode-summary"),
          false,
          null,
          "[{\"season\": 1, \"media_id\": 21}, {\"season\": 2, \"media_id\": 199}]",
          null,
          "none");

      assertThat(get("/v1/anime/%d/registration".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.anilistMediaIds.length()").isEqualTo(2);
                assertThat(body).extractingPath("$.anilistMediaIds[0].season").isEqualTo(1);
                assertThat(body).extractingPath("$.anilistMediaIds[0].mediaId").isEqualTo(21);
                assertThat(body).extractingPath("$.anilistMediaIds[1].season").isEqualTo(2);
                assertThat(body).extractingPath("$.anilistMediaIds[1].mediaId").isEqualTo(199);
                assertThat(body).extractingPath("$.sourceToggles").isNull();
                assertThat(body).extractingPath("$.withdrawnAt").isNull();
                assertThat(body).extractingPath("$.useSubtitle").isEqualTo(false);
                assertThat(body).extractingPath("$.subtitleBasis.ordinals").asArray().isEmpty();
                assertThat(body).extractingPath("$.subtitleBasis.fromOrdinal").isNull();
              });
    }

    /**
     * SPEC-FDH-135-plot-basis-api 케이스 8 — 등록 갱신이 전체 덮어쓰기라, 편집 화면이 이 값을 프리필하지 못하면 저장할 때마다 자막 보충과 사람이
     * 고른 회차가 지워진다.
     */
    @Test
    @DisplayName("자막 보충과 회차 지정이 등록 설정 응답에 실린다")
    void readsSubtitleModeAndBasis() {
      GuideGenJobFixtures.insertRegistrationSettings(
          guideGen(),
          ANIME_ID,
          "kaiju-no-8.fandom.com",
          List.of("episode-summary"),
          false,
          "{\"subs\": true}",
          "[{\"season\": 1, \"media_id\": 163132}]",
          null,
          "none");
      guideGen()
          .sql(
              """
              UPDATE onboarding_config
                 SET use_subtitle = true, subtitle_basis_ordinals = '{101,106}',
                     subtitle_basis_from = 121
               WHERE anime_id = :animeId
              """)
          .param("animeId", ANIME_ID)
          .update();

      assertThat(get("/v1/anime/%d/registration".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.useSubtitle").isEqualTo(true);
                assertThat(body)
                    .extractingPath("$.subtitleBasis.ordinals")
                    .asArray()
                    .containsExactly(101, 106);
                assertThat(body).extractingPath("$.subtitleBasis.fromOrdinal").isEqualTo(121);
              });
    }
  }

  @Nested
  @DisplayName("차단 신호")
  class BlockingSignals {

    /** 케이스 6 — 미해소 매핑과 미확정 부재를 각각 센다. 이미 붙은 매핑은 세지 않는다. */
    @Test
    @DisplayName("미해소 매핑과 미확정 부재를 갈라 센다")
    void countsUnresolvedMappingsAndUnconfirmedAbsences() {
      for (int index = 0; index < 21; index++) {
        OverviewFixtures.insertUnresolvedSubtitleMapping(
            guideGen(), ANIME_ID, "subs", "ONE PIECE", "file-%d.srt".formatted(index));
      }
      OverviewFixtures.insertAutoMappedSubtitle(
          guideGen(), ANIME_ID, "subs", "ONE PIECE", "mapped.srt", 1);
      for (int ordinal = 1; ordinal <= 3; ordinal++) {
        OverviewFixtures.insertUnconfirmedAbsence(guideGen(), ANIME_ID, "subs", ordinal);
      }
      OverviewFixtures.insertUnresolvedSubtitleMapping(
          guideGen(), OTHER_ANIME_ID, "subs", "OTHER", "other.srt");

      assertThat(get("/v1/anime/%d/blocking-signals".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.subtitleMappingUnresolvedCount").isEqualTo(21);
                assertThat(body).extractingPath("$.subtitleAbsenceUnconfirmedCount").isEqualTo(3);
              });
    }

    /** 케이스 7 — 신호가 없어도 200이다. 배너를 숨기는 것은 화면 몫이라 서버는 0을 말한다. */
    @Test
    @DisplayName("신호가 없으면 0·0이고 그래도 200이다")
    void answersZeroWhenNothingBlocks() {
      assertThat(get("/v1/anime/%d/blocking-signals".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.subtitleMappingUnresolvedCount").isEqualTo(0);
                assertThat(body).extractingPath("$.subtitleAbsenceUnconfirmedCount").isEqualTo(0);
              });
    }
  }

  @Nested
  @DisplayName("미소화 명령")
  class PendingCommands {

    /** 케이스 8 — 소화·취소분은 빠지고 미소화만 시간 역순으로 남는다. */
    @Test
    @DisplayName("미소화 명령만 시간 역순으로 실린다")
    void listsOpenCommandsNewestFirst() {
      UUID older = UUID.randomUUID();
      UUID newer = UUID.randomUUID();
      OverviewFixtures.insertOpenCommand(
          guideGen(), older, ANIME_ID, "block_regen", viewTargetKey(1, "ko"), at(1));
      OverviewFixtures.insertOpenCommand(
          guideGen(), newer, ANIME_ID, "retranslate", viewTargetKey(2, "en"), at(2));
      OverviewFixtures.insertFulfilledCommand(
          guideGen(), UUID.randomUUID(), ANIME_ID, "block_regen", viewTargetKey(3, "ko"), at(3));
      OverviewFixtures.insertCanceledCommand(
          guideGen(), UUID.randomUUID(), ANIME_ID, "block_regen", viewTargetKey(4, "ko"), at(4));

      assertThat(get("/v1/anime/%d/pending-commands".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.items.length()").isEqualTo(2);
                assertThat(body).extractingPath("$.items[0].commandId").isEqualTo(newer.toString());
                assertThat(body).extractingPath("$.items[1].commandId").isEqualTo(older.toString());
              });
    }

    /** 케이스 9 — 뷰 4튜플 대상은 «몇 화 · 언어 · 블록 표시명»으로 조립된다. */
    @Test
    @DisplayName("뷰 대상 명령의 라벨이 회차·언어·블록 표시명으로 선다")
    void assemblesViewTargetLabel() {
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "block_regen",
          "{\"anime_id\": %d, \"boundary_n\": 12, \"lang\": \"ko\", \"block_type\": \"character-graph\"}"
              .formatted(ANIME_ID),
          at(1));

      assertThat(get("/v1/anime/%d/pending-commands".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.items[0].targetLabel")
          .isEqualTo("12화 · KO · 인물 관계도");
    }

    /** 케이스 10 — 표기 교정 대상은 등재에서 이름을 얻고, 등재가 없으면 식별자 원형으로 접힌다. */
    @Test
    @DisplayName("표기 교정 라벨은 등재 표기로, 등재가 없으면 식별자로 선다")
    void assemblesGlossaryLabelWithIdentifierFallback() {
      String namedEntity = "21:character:ferdinand";
      String orphanEntity = "21:term:gone";
      OverviewFixtures.insertGlossaryEntry(guideGen(), ANIME_ID, namedEntity, "Ferdinand", "페르디난트");
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "glossary_correct",
          "{\"entity_id\": \"%s\", \"lang\": \"ko\"}".formatted(namedEntity),
          at(2));
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "glossary_correct",
          "{\"entity_id\": \"%s\", \"lang\": \"ko\"}".formatted(orphanEntity),
          at(1));

      assertThat(get("/v1/anime/%d/pending-commands".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body)
                    .extractingPath("$.items[0].targetLabel")
                    .isEqualTo("표기 교정 · 페르디난트");
                assertThat(body)
                    .extractingPath("$.items[1].targetLabel")
                    .isEqualTo("표기 교정 · " + orphanEntity);
              });
    }

    /** 케이스 11 — 잠기는 버튼이 이 카드에 있으므로 잠금 판정이 목록과 함께 온다. */
    @Test
    @DisplayName("활성 잡이 있으면 발주 잠금 판정이 참이다")
    void reportsActiveJobLock() {
      registerWithTitle();

      assertThat(get("/v1/anime/%d/pending-commands".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.hasActiveJob")
          .isEqualTo(false);

      insertJob("queued", 1, 3, null, null, at(1));

      assertThat(get("/v1/anime/%d/pending-commands".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.hasActiveJob").isEqualTo(true);
                assertThat(body).extractingPath("$.items.length()").isEqualTo(0);
              });
    }

    /** 케이스 12 — 대상 뷰를 지정하면 그 뷰의 명령만 남는다. 뷰를 대상으로 갖지 않는 유형은 자연히 빠진다. */
    @Test
    @DisplayName("대상 뷰를 지정하면 그 뷰의 명령만 남는다")
    void narrowsByViewKey() {
      UUID target = UUID.randomUUID();
      OverviewFixtures.insertOpenCommand(
          guideGen(), target, ANIME_ID, "block_regen", viewTargetKey(3, "ko"), at(1));
      OverviewFixtures.insertOpenCommand(
          guideGen(), UUID.randomUUID(), ANIME_ID, "block_regen", viewTargetKey(4, "ko"), at(2));
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "glossary_correct",
          "{\"entity_id\": \"21:term:marines\", \"lang\": \"ko\"}",
          at(3));

      assertThat(
              get(
                  "/v1/anime/%d/pending-commands?viewKey=%d:3:ko:episode-summary"
                      .formatted(ANIME_ID, ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.items.length()").isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.items[0].commandId")
                    .isEqualTo(target.toString());
              });
    }

    /** 대상 뷰 값의 형태가 어긋나면 조회 파라미터 위반이다 — 목록을 비워 돌려주면 «명령이 없다»로 오독된다. */
    @Test
    @DisplayName("대상 뷰 값의 형태가 어긋나면 400 invalid-query다")
    void rejectsMalformedViewKey() {
      assertThat(get("/v1/anime/%d/pending-commands?viewKey=21:ko".formatted(ANIME_ID)))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }

    /** 케이스 26 — 계약이 유형을 늘려도 목록은 살고, 라벨은 유형 슬러그로 접힌다. */
    @Test
    @DisplayName("표에 없는 유형도 행이 살고 라벨이 슬러그로 접힌다")
    void keepsUnknownCommandTypeWithSlugLabel() {
      OverviewFixtures.insertCommandWithUnknownType(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "future_command",
          "{\"anime_id\": %d, \"widget_id\": \"w-1\"}".formatted(ANIME_ID),
          at(1));

      assertThat(get("/v1/anime/%d/pending-commands".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.items.length()").isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.items[0].commandType")
                    .isEqualTo("future_command");
                assertThat(body)
                    .extractingPath("$.items[0].targetLabel")
                    .isEqualTo("future_command · anime_id=21, widget_id=w-1");
              });
    }
  }

  @Nested
  @DisplayName("실행 이력")
  class Jobs {

    /** 케이스 13 — 전량이 발주 시각 역순으로 온다. 상한도 페이징도 없다. */
    @Test
    @DisplayName("그 작품의 잡 전량이 발주 시각 역순으로 온다")
    void listsEveryJobNewestFirst() {
      UUID first = insertJob("succeeded", 1, 3, 3, "run-1", at(1));
      UUID second = insertJob("failed", 4, 6, null, "run-2", at(2));
      UUID third = insertJob("running", 4, 6, null, "run-3", at(3));
      GuideGenJobFixtures.insertDetailedJob(
          guideGen(), UUID.randomUUID(), OTHER_ANIME_ID, detail("queued", 1, 3, null, null, at(4)));

      assertThat(get("/v1/anime/%d/jobs".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.items.length()").isEqualTo(3);
                assertThat(body).extractingPath("$.items[0].jobId").isEqualTo(third.toString());
                assertThat(body).extractingPath("$.items[1].jobId").isEqualTo(second.toString());
                assertThat(body).extractingPath("$.items[2].jobId").isEqualTo(first.toString());
                assertThat(body)
                    .extractingPath("$.items[0].traceUrl")
                    .isEqualTo(LANGFUSE_BASE + "/trace/run-3");
              });
    }

    /** 케이스 14 — 단계 사전은 11키(자막 줄거리 단계 포함)가 늘 실리고 단계별 네 값이 계약 원문 그대로 전달된다. */
    @Test
    @DisplayName("단계 사전이 11키를 원문 이름으로, 단계별 네 값을 API 표기로 나른다")
    void carriesStageStatesUntouched() {
      UUID jobId = insertJob("running", 1, 3, null, "run-1", at(1));
      GuideGenJobFixtures.insertStepState(
          guideGen(), jobId, ANIME_ID, "collect", "collect:unit:1", "done", false);
      GuideGenJobFixtures.insertStepState(
          guideGen(), jobId, ANIME_ID, "collect", "collect:unit:2", "failed", true);

      assertThat(get("/v1/anime/%d/jobs".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.items[0].stageStates.length()").isEqualTo(11);
                assertThat(body)
                    .extractingPath("$.items[0].stageStates.subtitle_synopsis.status")
                    .isEqualTo("pending");
                assertThat(body)
                    .extractingPath("$.items[0].stageStates.collect.status")
                    .isEqualTo("failed");
                assertThat(body)
                    .extractingPath("$.items[0].stageStates.collect.unitCount")
                    .isEqualTo(2);
                assertThat(body)
                    .extractingPath("$.items[0].stageStates.collect.succeededCount")
                    .isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.items[0].stageStates.collect.isolatedCount")
                    .isEqualTo(1);
                assertThat(body)
                    .extractingPath("$.items[0].stageStates.materialize.status")
                    .isEqualTo("pending");
              });
    }

    /** 케이스 15 — 공집합 잡은 구간을 말하지 않는 잡이라 «구간 없음»과 뜻이 다르다. */
    @Test
    @DisplayName("공집합 잡의 표식이 구간 없음과 갈린다")
    void distinguishesEmptyRangeFromAbsentRange() {
      UUID emptyJob = UUID.randomUUID();
      GuideGenJobFixtures.insertDetailedJob(
          guideGen(),
          emptyJob,
          ANIME_ID,
          new JobDetail(
              "incremental",
              "succeeded",
              null,
              null,
              true,
              null,
              null,
              true,
              null,
              null,
              null,
              null,
              at(2)));
      insertJob("succeeded", 1, 3, 3, "run-1", at(1));

      assertThat(get("/v1/anime/%d/jobs".formatted(ANIME_ID)))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.items[0].jobId").isEqualTo(emptyJob.toString());
                assertThat(body).extractingPath("$.items[0].requestedRange").isNull();
                assertThat(body).extractingPath("$.items[0].requestedIsEmpty").isEqualTo(true);
                assertThat(body).extractingPath("$.items[0].effectiveIsEmpty").isEqualTo(true);
                assertThat(body).extractingPath("$.items[1].requestedRange.start").isEqualTo(1);
                assertThat(body).extractingPath("$.items[1].requestedRange.end").isEqualTo(3);
                assertThat(body).extractingPath("$.items[1].requestedIsEmpty").isEqualTo(false);
                assertThat(body).extractingPath("$.items[1].effectiveRange.end").isEqualTo(3);
              });
    }
  }

  private void registerWithTitle() {
    GuideGenJobFixtures.registerAnime(guideGen(), ANIME_ID);
    GuideGenJobFixtures.insertAnimeMeta(guideGen(), ANIME_ID, "원피스", "ONE PIECE", null, null);
  }

  private UUID insertJob(
      String status,
      Integer requestedStart,
      Integer requestedEnd,
      Integer effectiveEnd,
      String traceId,
      OffsetDateTime queuedAt) {
    UUID jobId = UUID.randomUUID();
    GuideGenJobFixtures.insertDetailedJob(
        guideGen(),
        jobId,
        ANIME_ID,
        detail(status, requestedStart, requestedEnd, effectiveEnd, traceId, queuedAt));
    return jobId;
  }

  private static JobDetail detail(
      String status,
      Integer requestedStart,
      Integer requestedEnd,
      Integer effectiveEnd,
      String traceId,
      OffsetDateTime queuedAt) {
    return new JobDetail(
        "onboarding",
        status,
        requestedStart,
        requestedEnd,
        false,
        effectiveEnd == null ? null : 1,
        effectiveEnd,
        effectiveEnd == null ? null : false,
        traceId,
        null,
        null,
        null,
        queuedAt);
  }

  private static String viewTargetKey(int boundary, String lang) {
    return "{\"anime_id\": %d, \"boundary_n\": %d, \"lang\": \"%s\", \"block_type\": \"episode-summary\"}"
        .formatted(ANIME_ID, boundary, lang);
  }

  private static OffsetDateTime at(int hourOffset) {
    return BASE_TIME.plusHours(hourOffset);
  }

  private org.springframework.test.web.servlet.assertj.MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  /**
   * 방금 발급된 세션.
   *
   * <p>슬라이스가 쓰는 고정 시각을 그대로 쓰면 실제 시계 위에서 이미 만료된 세션이 된다 — 여기서 확인하려는 것은 만료 규칙이 아니라 조회 응답이므로 «지금» 발급한다.
   */
  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
