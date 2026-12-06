package com.yris.admin.animemeta;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.crossdb.core.entity.Season;
import com.yris.admin.crossdb.core.repository.SeasonRepository;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 시즌 표시 번호 조회·저장을 <strong>실제 core 스키마 위에서</strong> HTTP로 돌린다(SPEC-FDH-371-api 케이스 9~16).
 *
 * <p>표시 번호 식이 조회 SQL에 있고(ARCH-FDH-371 D-2) 칸의 기본값·CHECK가 core-api 마이그레이션에 있어, 둘 다 실물 스키마에서만 확인된다.
 * 응답 모양(ARCH §5)이 화면과의 계약이라 HTTP로 두드린다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class SeasonDisplayIT {

  @Autowired private MockMvcTester mvc;

  @Autowired private SeasonRepository seasonRepository;

  @Autowired
  @Qualifier("coreTransactionManager")
  private PlatformTransactionManager coreTransactionManager;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @AfterEach
  void clearCore() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Nested
  @DisplayName("시즌 조회")
  class Listing {

    @Test
    @DisplayName("케이스 9 — 시즌·회차 오름차순으로 시작 번호와 회차마다 세 번호를 싣는다")
    void listsSeasonsWithDisplayNumbers() {
      long animeId = twoSeasonAnime();
      core()
          .sql(
              "UPDATE season SET display_start_number = 0 WHERE anime_id = :a AND season_number = 2")
          .param("a", animeId)
          .update();

      assertThat(get(animeId))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(
              """
              {"seasons": [
                {"seasonNumber": 1, "displayStartNumber": 1, "episodes": [
                  {"absoluteNumber": 1, "episodeNumber": 1, "displayEpisodeNumber": 1},
                  {"absoluteNumber": 2, "episodeNumber": 2, "displayEpisodeNumber": 2},
                  {"absoluteNumber": 3, "episodeNumber": 3, "displayEpisodeNumber": 3}]},
                {"seasonNumber": 2, "displayStartNumber": 0, "episodes": [
                  {"absoluteNumber": 4, "episodeNumber": 1, "displayEpisodeNumber": 0},
                  {"absoluteNumber": 5, "episodeNumber": 2, "displayEpisodeNumber": 1}]}]}
              """);
    }

    @Test
    @DisplayName("케이스 10 — 적재된 시즌이 없으면 200과 빈 seasons다")
    void emptyWhenNoSeason() {
      long animeId = BlockLayoutFixtures.insertAnime(core());

      assertThat(get(animeId)).hasStatusOk().bodyJson().isStrictlyEqualTo("{\"seasons\": []}");
    }

    @Test
    @DisplayName("케이스 11 — 없는 작품은 404 anime-not-found다")
    void unknownAnimeIsNotFound() {
      assertThat(get(999_999))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("anime-not-found");
    }
  }

  @Nested
  @DisplayName("시작 번호 저장")
  class Update {

    @Test
    @DisplayName("케이스 12·13 — 그 시즌만 바뀌고 바뀐 한 줄을 돌려주며, 같은 요청을 다시 보내도 같다")
    void updatesOnlyThatSeason() {
      long animeId = twoSeasonAnime();
      String expected =
          """
          {"seasonNumber": 1, "displayStartNumber": 0, "episodes": [
            {"absoluteNumber": 1, "episodeNumber": 1, "displayEpisodeNumber": 0},
            {"absoluteNumber": 2, "episodeNumber": 2, "displayEpisodeNumber": 1},
            {"absoluteNumber": 3, "episodeNumber": 3, "displayEpisodeNumber": 2}]}
          """;

      assertThat(put(animeId, 1, "{\"displayStartNumber\": 0}"))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(expected);
      assertThat(put(animeId, 1, "{\"displayStartNumber\": 0}"))
          .hasStatusOk()
          .bodyJson()
          .isStrictlyEqualTo(expected);

      assertThat(displayStart(animeId, 1)).isZero();
      assertThat(displayStart(animeId, 2)).as("다른 시즌은 그대로다").isEqualTo(1);
    }

    @Test
    @DisplayName("케이스 14 — 음수·소수·문자열·null·키 누락·int 범위 밖은 400 invalid-request이고 DB는 그대로다")
    void rejectsNonNaturalNumbers() {
      long animeId = twoSeasonAnime();

      for (String body :
          new String[] {
            "{\"displayStartNumber\": -1}",
            "{\"displayStartNumber\": 10000}",
            "{\"displayStartNumber\": 1.5}",
            "{\"displayStartNumber\": \"1\"}",
            "{\"displayStartNumber\": null}",
            "{}",
            "{\"displayStartNumber\": 2147483648}"
          }) {
        assertThat(put(animeId, 1, body))
            .as(body)
            .hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
      assertThat(displayStart(animeId, 1)).isEqualTo(1);
    }

    @Test
    @DisplayName("케이스 14 — 경로의 시즌 번호가 정수가 아니면 프레임워크가 400 invalid-request로 막는다")
    void rejectsNonIntegerSeasonNumber() {
      long animeId = twoSeasonAnime();

      assertThat(
              mvc.put()
                  .uri("/v1/anime/{animeId}/seasons/abc/display-start", animeId)
                  .session(
                      AdminSessionTestSupport.authenticatedSession(
                          AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"displayStartNumber\": 0}")
                  .exchange())
          .hasStatus(HttpStatus.BAD_REQUEST)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("케이스 15 — 없는 시즌은 404 season-not-found, 없는 작품은 404 anime-not-found다")
    void unknownTargetIsNotFound() {
      long animeId = twoSeasonAnime();

      assertThat(put(animeId, 9, "{\"displayStartNumber\": 0}"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("season-not-found");
      assertThat(put(999_999, 1, "{\"displayStartNumber\": 0}"))
          .hasStatus(HttpStatus.NOT_FOUND)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("anime-not-found");
    }
  }

  /** 케이스 16 — 메타 게시가 시즌을 세우는 경로({@code Season.of} + {@code save})는 시작 번호를 싣지 않아 DB 기본값 1을 받는다. */
  @Test
  @DisplayName("케이스 16 — 엔티티로 세운 새 시즌은 시작 번호 1이다")
  void newSeasonGetsDatabaseDefault() {
    long animeId = BlockLayoutFixtures.insertAnime(core());

    new TransactionTemplate(coreTransactionManager)
        .executeWithoutResult(status -> seasonRepository.save(Season.of(animeId, 1)));

    assertThat(displayStart(animeId, 1)).isEqualTo(1);
  }

  /** 시즌 1 = 통산 1~3, 시즌 2 = 통산 4~5. */
  private long twoSeasonAnime() {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    long first = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
    long second = BlockLayoutFixtures.insertSeason(core(), animeId, 2);
    BlockLayoutFixtures.insertEpisodes(core(), animeId, first, 1, 3);
    BlockLayoutFixtures.insertEpisodes(core(), animeId, second, 4, 2);
    return animeId;
  }

  private int displayStart(long animeId, int seasonNumber) {
    return core()
        .sql("SELECT display_start_number FROM season WHERE anime_id = :a AND season_number = :s")
        .param("a", animeId)
        .param("s", seasonNumber)
        .query(Integer.class)
        .single();
  }

  private MvcTestResult get(long animeId) {
    return mvc.get()
        .uri("/v1/anime/{animeId}/seasons", animeId)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private MvcTestResult put(long animeId, int seasonNumber, String body) {
    return mvc.put()
        .uri("/v1/anime/{animeId}/seasons/{seasonNumber}/display-start", animeId, seasonNumber)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }
}
