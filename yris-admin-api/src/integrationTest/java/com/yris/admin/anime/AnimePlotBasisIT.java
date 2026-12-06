package com.yris.admin.anime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.AnilistMediaId;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SourceToggles;
import com.yris.admin.anime.dto.interdomain.command.AnimeRegistrationCommand.SubtitleBasis;
import com.yris.admin.anime.service.AnimeService;
import com.yris.admin.anime.service.OnboardingContractGateway;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 회차별 줄거리 원천 조회({@code GET /v1/anime/{animeId}/plot-basis})를 <strong>실제 계약 뷰 위에서</strong> 돌린다 —
 * SPEC-FDH-135-plot-basis-api 케이스 9·10·11.
 *
 * <p>HTTP로 두드리는 것은 응답의 모양이 곧 화면과의 계약이라서다. 회차 목록·개요 카드·잡 실행 카드가 이 응답 하나를 함께 읽으므로, {@code state}를 가르는
 * 규칙이 여기서 갈리면 세 화면이 한꺼번에 틀린다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class AnimePlotBasisIT {

  @Autowired private MockMvcTester mvc;

  @Autowired private AnimeService animeService;

  @Autowired private OnboardingContractGateway onboardingContractGateway;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearBothDatabases() {
    guideGen().sql("DELETE FROM episode_plot_basis").update();
    guideGen().sql("DELETE FROM episode_axis").update();
    guideGen().sql("DELETE FROM pipeline_job").update();
    guideGen().sql("DELETE FROM onboarding_config").update();
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  /** 판정이 있으면 그 원천, 없으면 수집이 끝난 회차는 위키, 그 밖(수집 전·실패·빈 줄거리)은 아직 정해지지 않은 회차다. */
  @Test
  @DisplayName("회차마다 판정 → 수집 성공 = 위키 → 그 밖 = 정해지지 않음 순으로 원천을 가른다")
  void derivesEachEpisodeState() {
    long animeId = animeService.register(command(true, new SubtitleBasis(List.of(3), 5))).animeId();
    insertAxis(animeId, 1, "success");
    insertDecision(animeId, 1, "subtitle", "thin_wiki_plot", 112);
    insertAxis(animeId, 2, "success");
    insertAxis(animeId, 3, "pending");
    insertAxis(animeId, 4, "empty_plot");

    assertThat(get(animeId))
        .hasStatusOk()
        .bodyJson()
        .satisfies(
            body -> {
              assertThat(body).extractingPath("$.useSubtitle").isEqualTo(true);
              assertThat(body)
                  .extractingPath("$.subtitleBasis.ordinals")
                  .asArray()
                  .containsExactly(3);
              assertThat(body).extractingPath("$.subtitleBasis.fromOrdinal").isEqualTo(5);
              assertThat(body).extractingPath("$.episodes.length()").isEqualTo(4);
              assertThat(body).extractingPath("$.episodes[0].episodeOrdinal").isEqualTo(1);
              assertThat(body).extractingPath("$.episodes[0].state").isEqualTo("subtitle");
              assertThat(body).extractingPath("$.episodes[0].reason").isEqualTo("thin_wiki_plot");
              assertThat(body).extractingPath("$.episodes[0].wikiEnglishChars").isEqualTo(112);
              assertThat(body).extractingPath("$.episodes[1].state").isEqualTo("wiki");
              assertThat(body).extractingPath("$.episodes[1].reason").isNull();
              assertThat(body).extractingPath("$.episodes[1].wikiEnglishChars").isNull();
              assertThat(body).extractingPath("$.episodes[2].state").isEqualTo("pending");
              assertThat(body).extractingPath("$.episodes[3].state").isEqualTo("pending");
            });
  }

  /** 케이스 10 — 회차 축이 있어도 등록 설정이 없거나 물렀으면 회차 목록을 그리지 않는다. */
  @Test
  @DisplayName("등록 설정이 없거나 철회됐으면 자막 보충 꺼짐·빈 지정·빈 회차다")
  void returnsNothingWithoutAnActiveRegistration() {
    long unregistered = insertAnimeWithoutRegistration();
    insertAxis(unregistered, 1, "success");
    long withdrawn =
        animeService.register(command(true, new SubtitleBasis(List.of(1), null))).animeId();
    insertAxis(withdrawn, 1, "pending");
    onboardingContractGateway.withdraw(withdrawn, "kyp");

    for (long animeId : List.of(unregistered, withdrawn)) {
      assertThat(get(animeId))
          .hasStatusOk()
          .bodyJson()
          .satisfies(
              body -> {
                assertThat(body).extractingPath("$.useSubtitle").isEqualTo(false);
                assertThat(body).extractingPath("$.subtitleBasis.ordinals").asArray().isEmpty();
                assertThat(body).extractingPath("$.subtitleBasis.fromOrdinal").isNull();
                assertThat(body).extractingPath("$.episodes").asArray().isEmpty();
              });
    }
  }

  @Test
  @DisplayName("없는 작품은 404 anime-not-found다")
  void rejectsUnknownAnime() {
    assertThat(get(999_999L))
        .hasStatus(404)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("anime-not-found");
  }

  // ─────────────────────────── 픽스처 ───────────────────────────

  private static AnimeRegistrationCommand command(Boolean useSubtitle, SubtitleBasis basis) {
    return new AnimeRegistrationCommand(
        "kaiju-no-8.fandom.com",
        List.of(new AnilistMediaId(1, 163_132)),
        207_468L,
        List.of("episode-summary"),
        "none",
        new SourceToggles(true, false),
        useSubtitle,
        basis,
        "kyp");
  }

  /** 운영에서 어드민은 이 테이블에 권한이 없다 — 픽스처 주입은 테스트 커넥션에서만 가능한 경로다. */
  private void insertAxis(long animeId, int ordinal, String collectionStatus) {
    guideGen()
        .sql(
            """
            INSERT INTO episode_axis
                   (anime_id, episode_ordinal, season, in_season_no, source_revision,
                    collection_status)
            VALUES (:animeId, :ordinal, 1, :ordinal, 'fixture', :status)
            """)
        .param("animeId", animeId)
        .param("ordinal", ordinal)
        .param("status", collectionStatus)
        .update();
  }

  private void insertDecision(
      long animeId, int ordinal, String basis, String reason, int wikiEnglishChars) {
    guideGen()
        .sql(
            """
            INSERT INTO episode_plot_basis
                   (anime_id, episode_ordinal, basis, reason, wiki_english_chars, threshold_chars)
            VALUES (:animeId, :ordinal, :basis, :reason, :chars, 1500)
            """)
        .param("animeId", animeId)
        .param("ordinal", ordinal)
        .param("basis", basis)
        .param("reason", reason)
        .param("chars", wikiEnglishChars)
        .update();
  }

  /** 등록 설정 없이 작품 행만 — 계약 호출이 실패한 뒤 남는 상태와 같은 모양이다. */
  private long insertAnimeWithoutRegistration() {
    Long translationId =
        core()
            .sql("INSERT INTO translation DEFAULT VALUES RETURNING id")
            .query(Long.class)
            .single();
    return core()
        .sql(
            """
            INSERT INTO anime (title_translation_id, publish_status)
            VALUES (:translationId, 'closed') RETURNING id
            """)
        .param("translationId", translationId)
        .query(Long.class)
        .single();
  }

  private MvcTestResult get(long animeId) {
    return mvc.get()
        .uri("/v1/anime/%d/plot-basis".formatted(animeId))
        .session(session())
        .exchange();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
