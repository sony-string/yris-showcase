package com.yris.cowatch.catalog;

import static com.yris.cowatch.catalog.SqlOutcome.OK;
import static com.yris.cowatch.catalog.SqlOutcome.violation;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 같이보기 작품·회차 표의 유일·CHECK·기본값 검사. 표시 이름의 {@code #n}은 {@code
 * yris-docs/story/fdh-230-같이보기-작품-회차-수집/fdh-264-작품-조회-서버/spec.md} 케이스 표 번호다.
 *
 * <p>Flyway가 적재한 공유 컨테이너의 {@code yris_cowatch} 위에서 돈다. 테스트마다 트랜잭션이 롤백되므로 고정 번호(TMDB·넷플릭스 ID)를 테스트끼리
 * 다시 써도 된다. 위반은 {@link SqlOutcome#inSavepoint}로 되감아 한 테스트에서 위반 뒤의 성공까지 이어 본다.
 */
@PostgresDataJpaTest
class CatalogTableConstraintsTest {

  private static final String UNIQUE = "23505";
  private static final String CHECK = "23514";

  @Autowired private DataSource dataSource;

  private JdbcTemplate template;
  private JdbcClient jdbc;

  @BeforeEach
  void setUp() {
    template = new JdbcTemplate(dataSource);
    jdbc = JdbcClient.create(template);
  }

  @Nested
  @DisplayName("유일 인덱스")
  class UniqueIndexes {

    @Test
    @DisplayName("#2 — 살아 있는 두 작품의 (종류, TMDB 번호)가 같으면 막고, 지운 작품과는 겹쳐도 된다")
    void kindAndTmdbIdAreUniqueAmongLiveTitles() {
      insertTitle(1001);
      assertThat(attempt("INSERT INTO cowatch_title (tmdb_id) VALUES (1001)"))
          .as("종류를 비우면 둘 다 TV")
          .isEqualTo(violation(UNIQUE, "cowatch_title_tmdb_id_key"));
      assertThat(attempt("INSERT INTO cowatch_title (kind, tmdb_id) VALUES ('TV', 1001)"))
          .isEqualTo(violation(UNIQUE, "cowatch_title_tmdb_id_key"));

      jdbc.sql("UPDATE cowatch_title SET deleted_at = now() WHERE tmdb_id = 1001").update();
      assertThat(attempt("INSERT INTO cowatch_title (tmdb_id) VALUES (1001)")).isEqualTo(OK);
    }

    @Test
    @DisplayName("#2 — TMDB는 TV와 영화에 번호를 따로 매겨 TV 12429와 MOVIE 12429가 둘 다 들어가고, 같은 종류끼리는 막는다")
    void sameTmdbIdFitsOncePerKind() {
      assertThat(attempt("INSERT INTO cowatch_title (kind, tmdb_id) VALUES ('TV', 12429)"))
          .isEqualTo(OK);
      assertThat(attempt("INSERT INTO cowatch_title (kind, tmdb_id) VALUES ('MOVIE', 12429)"))
          .isEqualTo(OK);

      assertThat(attempt("INSERT INTO cowatch_title (kind, tmdb_id) VALUES ('MOVIE', 12429)"))
          .isEqualTo(violation(UNIQUE, "cowatch_title_tmdb_id_key"));
      assertThat(attempt("INSERT INTO cowatch_title (kind, tmdb_id) VALUES ('TV', 12429)"))
          .isEqualTo(violation(UNIQUE, "cowatch_title_tmdb_id_key"));

      jdbc.sql(
              "UPDATE cowatch_title SET deleted_at = now() WHERE kind = 'MOVIE' AND tmdb_id = 12429")
          .update();
      assertThat(attempt("INSERT INTO cowatch_title (kind, tmdb_id) VALUES ('MOVIE', 12429)"))
          .as("지운 영화와는 겹쳐도 된다")
          .isEqualTo(OK);
    }

    @Test
    @DisplayName("#3 — 넷플릭스 회차는 작품을 넘어 살아 있는 회차끼리 유일하고, 지운 회차·빈 칸은 겹쳐도 된다")
    void netflixVideoIdIsUniqueAmongLiveEpisodes() {
      long first = insertTitle(2001);
      long second = insertTitle(2002);
      long firstSource = attachNetflixTitle(first, 80000001);
      long secondSource = attachNetflixTitle(second, 80000002);
      insertLinkedEpisode(first, 1, 81000001, firstSource);

      assertThat(attemptLinkedEpisode(second, 1, 81000001, secondSource))
          .isEqualTo(violation(UNIQUE, "cowatch_episode_netflix_video_id_key"));

      jdbc.sql("UPDATE cowatch_episode SET deleted_at = now() WHERE cowatch_title_id = ?")
          .param(first)
          .update();
      jdbc.sql("UPDATE cowatch_netflix_title SET deleted_at = now() WHERE id = ?")
          .param(firstSource)
          .update();
      jdbc.sql("UPDATE cowatch_title SET deleted_at = now() WHERE id = ?").param(first).update();
      assertThat(attemptLinkedEpisode(second, 1, 81000001, secondSource)).isEqualTo(OK);

      insertEpisode(second, 1, 2, 2);
      assertThat(attempt(episodeInsert(second, 1, 3, 3))).isEqualTo(OK);
    }

    @Test
    @DisplayName("#4 — 우리 회차는 살아 있는 회차끼리 유일하고, 빈 칸은 여럿이어도 된다")
    void episodeIdIsUniqueAmongLiveEpisodes() {
      long first = insertTitle(3001);
      long second = insertTitle(3002);
      jdbc.sql(
              """
              INSERT INTO cowatch_episode
                  (cowatch_title_id, season_number, episode_number, cumulative_number, episode_id,
                   tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number)
              VALUES (?, 1, 1, 1, 525, 1, 1, 1, 1)
              """)
          .param(first)
          .update();

      assertThat(
              attempt(
                  """
                  INSERT INTO cowatch_episode
                      (cowatch_title_id, season_number, episode_number, cumulative_number, episode_id,
                       tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number)
                  VALUES (?, 1, 1, 1, 525, 1, 1, 1, 1)
                  """,
                  second))
          .isEqualTo(violation(UNIQUE, "cowatch_episode_episode_id_key"));

      insertEpisode(second, 1, 1, 1);
      assertThat(attempt(episodeInsert(second, 1, 2, 2))).isEqualTo(OK);
    }

    @Test
    @DisplayName("#10 — 한 작품에 같은 넷플릭스 작품을 둘 붙이지 못하고, 뗀 뒤 다시 붙이거나 다른 작품에 붙이는 것은 된다")
    void netflixTitleIsUniquePerLiveAttachment() {
      long title = insertTitle(4001);
      long other = insertTitle(4002);
      long attached = attachNetflixTitle(title, 80004001);

      assertThat(attemptAttach(title, 80004001))
          .isEqualTo(violation(UNIQUE, "cowatch_netflix_title_title_netflix_key"));

      jdbc.sql("UPDATE cowatch_netflix_title SET deleted_at = now() WHERE id = ?")
          .param(attached)
          .update();
      assertThat(attemptAttach(title, 80004001)).isEqualTo(OK);
      assertThat(attemptAttach(other, 80004001)).isEqualTo(OK);
    }
  }

  @Nested
  @DisplayName("작품 안 번호와 재배치")
  class Renumbering {

    @Test
    @DisplayName("#5 — 같은 작품에 같은 (시즌, 화)나 같은 통산 번호를 넣으면 문장 끝에서 막는다")
    void numbersAreUniqueWithinTitle() {
      long title = insertTitle(5001);
      insertEpisode(title, 1, 1, 1);

      // TMDB 원래 번호가 겹치면 그 인덱스가 먼저 막으므로 직접 추가한 회차로 같은 (시즌, 화)를 넣는다
      assertThat(
              attempt(
                  """
                  INSERT INTO cowatch_episode
                      (cowatch_title_id, season_number, episode_number, cumulative_number,
                       number_source, runtime_sec, runtime_source)
                  VALUES (?, 1, 1, 2, 'MANUAL', 1500, 'MANUAL')
                  """,
                  title))
          .isEqualTo(violation(UNIQUE, "cowatch_episode_season_episode_key"));
      assertThat(attempt(episodeInsert(title, 1, 2, 1)))
          .isEqualTo(violation(UNIQUE, "cowatch_episode_cumulative_number_key"));
    }

    @Test
    @DisplayName("#6 — 12화 작품의 5화 뒤를 한 문장으로 한 칸씩 밀 수 있다")
    void shiftsCumulativeNumbersInOneStatement() {
      long title = insertTitle(6001);
      for (int number = 1; number <= 12; number++) {
        insertEpisode(title, 1, number, number);
      }

      assertThat(
              attempt(
                  """
                  UPDATE cowatch_episode SET cumulative_number = cumulative_number + 1
                   WHERE cowatch_title_id = ? AND cumulative_number >= 5
                  """,
                  title))
          .isEqualTo(OK);
      assertThat(
              jdbc.sql(
                      """
                      SELECT cumulative_number FROM cowatch_episode
                       WHERE cowatch_title_id = ? ORDER BY cumulative_number
                      """)
                  .param(title)
                  .query(Integer.class)
                  .list())
          .containsExactly(1, 2, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13);
    }

    @Test
    @DisplayName("#7 — 통산 번호 검사를 미루면 두 문장으로 맞바꿔도 커밋 시점 검사를 통과한다")
    void deferredSwapPassesAtCommitCheck() {
      long title = insertTitle(7001);
      long first = insertEpisode(title, 1, 1, 1);
      long second = insertEpisode(title, 1, 2, 2);

      jdbc.sql("SET CONSTRAINTS cowatch_episode_cumulative_number_key DEFERRED").update();
      setCumulative(first, 2);
      setCumulative(second, 1);

      assertThat(attempt("SET CONSTRAINTS cowatch_episode_cumulative_number_key IMMEDIATE"))
          .isEqualTo(OK);
    }

    @Test
    @DisplayName("#7 — 통산 번호 검사를 미뤄도 진짜 중복이 남으면 커밋 시점 검사에서 막는다")
    void deferredDuplicateFailsAtCommitCheck() {
      long title = insertTitle(7002);
      long first = insertEpisode(title, 1, 1, 1);
      insertEpisode(title, 1, 2, 2);

      jdbc.sql("SET CONSTRAINTS cowatch_episode_cumulative_number_key DEFERRED").update();
      setCumulative(first, 2);

      assertThat(attempt("SET CONSTRAINTS cowatch_episode_cumulative_number_key IMMEDIATE"))
          .isEqualTo(violation(UNIQUE, "cowatch_episode_cumulative_number_key"));
    }

    @Test
    @DisplayName("#8 — 우리 회차 525·526을 한 문장으로 맞바꾸면 막고, 둘을 비운 뒤 하나씩 채우면 된다")
    void swapsEpisodeIdsOnlyThroughEmptying() {
      long title = insertTitle(8001);
      long first = insertEpisode(title, 1, 1, 1);
      long second = insertEpisode(title, 1, 2, 2);
      setEpisodeId(first, 525L);
      setEpisodeId(second, 526L);

      assertThat(
              attempt(
                  """
                  UPDATE cowatch_episode
                     SET episode_id = CASE episode_id WHEN 525 THEN 526 WHEN 526 THEN 525 END
                   WHERE episode_id IN (525, 526)
                  """))
          .isEqualTo(violation(UNIQUE, "cowatch_episode_episode_id_key"));

      jdbc.sql("UPDATE cowatch_episode SET episode_id = NULL WHERE id IN (?, ?)")
          .params(first, second)
          .update();
      assertThat(attempt("UPDATE cowatch_episode SET episode_id = 526 WHERE id = ?", first))
          .isEqualTo(OK);
      assertThat(attempt("UPDATE cowatch_episode SET episode_id = 525 WHERE id = ?", second))
          .isEqualTo(OK);
    }

    @Test
    @DisplayName("#9 — 넷플릭스 작품 A가 비운 회차 ID를 B 출처 회차가 받는다: 비우기 먼저면 되고, 채우기 먼저면 막는다")
    void movesNetflixVideoIdBetweenSources() {
      long title = insertTitle(9001);
      long sourceA = attachNetflixTitle(title, 80009001);
      long sourceB = attachNetflixTitle(title, 80009002);
      long fromA = insertLinkedEpisode(title, 1, 81009001, sourceA);
      long toB = insertEpisode(title, 1, 2, 2);

      assertThat(attempt(linkUpdate(), 81009001, sourceB, toB))
          .isEqualTo(violation(UNIQUE, "cowatch_episode_netflix_video_id_key"));

      assertThat(attempt(unlinkUpdate(), fromA)).isEqualTo(OK);
      assertThat(attempt(linkUpdate(), 81009001, sourceB, toB)).isEqualTo(OK);
    }
  }

  @Nested
  @DisplayName("CHECK 제약")
  class CheckConstraints {

    @Test
    @DisplayName("#11 — 링크 칸 네 개가 세 모양 밖이면 막는다")
    void rejectsBrokenLinkShapes() {
      long title = insertTitle(11001);
      long source = attachNetflixTitle(title, 80011001);

      assertThat(attemptLinkColumns(title, 1, 81011001L, source, null, null))
          .as("링크인데 종류(link_source) 없음")
          .isEqualTo(violation(CHECK, "cowatch_episode_link_state_check"));
      assertThat(attemptLinkColumns(title, 2, null, source, "AUTO", null))
          .as("빈 칸인데 출처(netflix_title_ref) 있음")
          .isEqualTo(violation(CHECK, "cowatch_episode_link_state_check"));
      assertThat(attemptLinkColumns(title, 3, 81011003L, source, "AUTO", 81011903L))
          .as("회차 ID와 사라진 ID 둘 다 있음")
          .isEqualTo(violation(CHECK, "cowatch_episode_link_state_check"));
      assertThat(attemptLinkColumns(title, 4, null, null, "MANUAL", 81011904L))
          .as("사라졌는데 출처 없음")
          .isEqualTo(violation(CHECK, "cowatch_episode_link_state_check"));
    }

    @Test
    @DisplayName("#12 — 빈 칸·AUTO 링크·사라짐(MANUAL, 출처·종류 남김) 세 모양은 모두 들어간다")
    void acceptsThreeLinkShapes() {
      long title = insertTitle(12001);
      long source = attachNetflixTitle(title, 80012001);

      assertThat(attemptLinkColumns(title, 1, null, null, null, null)).as("빈 칸").isEqualTo(OK);
      assertThat(attemptLinkColumns(title, 2, 81012002L, source, "AUTO", null))
          .as("AUTO 링크")
          .isEqualTo(OK);
      assertThat(attemptLinkColumns(title, 3, null, source, "MANUAL", 81012903L))
          .as("사라짐")
          .isEqualTo(OK);
    }

    @Test
    @DisplayName("#13 — 러닝타임 값과 출처는 짝으로만 들어가고, 둘 다 없는 것은 된다")
    void runtimeValueAndSourceComeInPairs() {
      long title = insertTitle(13001);
      String sql =
          """
          INSERT INTO cowatch_episode
              (cowatch_title_id, season_number, episode_number, cumulative_number,
               tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number,
               runtime_sec, runtime_source)
          VALUES (?, 1, ?, ?, 1, ?, 1, ?, ?, ?)
          """;

      assertThat(attempt(sql, title, 1, 1, 1, 1, 1500, null))
          .as("값 있고 출처 없음")
          .isEqualTo(violation(CHECK, "cowatch_episode_runtime_pair_check"));
      assertThat(attempt(sql, title, 2, 2, 2, 2, null, "TMDB"))
          .as("값 없고 출처 TMDB")
          .isEqualTo(violation(CHECK, "cowatch_episode_runtime_pair_check"));
      assertThat(attempt(sql, title, 3, 3, 3, 3, null, null)).as("둘 다 없음").isEqualTo(OK);
    }

    @Test
    @DisplayName("#14 — 공개 중인 작품은 지울 수 없다")
    void publishedTitleCannotBeDeleted() {
      long title = insertTitle(14001);
      jdbc.sql("UPDATE cowatch_title SET published = true WHERE id = ?").param(title).update();

      assertThat(attempt("UPDATE cowatch_title SET deleted_at = now() WHERE id = ?", title))
          .isEqualTo(violation(CHECK, "cowatch_title_deleted_unpublished_check"));
      assertThat(
              attempt(
                  "INSERT INTO cowatch_title (tmdb_id, published, deleted_at) VALUES (14002, true, now())"))
          .isEqualTo(violation(CHECK, "cowatch_title_deleted_unpublished_check"));
    }
  }

  @Nested
  @DisplayName("회차 번호 칸")
  class EpisodeNumbering {

    private static final String ORIGIN_CHECK = "cowatch_episode_number_origin_check";
    private static final String TMDB_KEY = "cowatch_episode_tmdb_key";
    private static final String GROUP_PAIR_CHECK = "cowatch_title_episode_group_pair_check";

    /** 직접 추가한 회차 — 원래 번호·자동 번호 넷이 NULL. */
    private static final Integer[] MANUALLY_ADDED = {null, null, null, null};

    @Test
    @DisplayName("#69 — TMDB 회차인데 원래 번호·자동 번호가 비었거나, 직접 추가한 회차인데 출처·러닝타임·빠짐 표시가 어긋나면 막는다")
    void rejectsBrokenNumberOrigins() {
      long title = insertTitle(69001);

      assertThat(
              attempt(
                  """
                  INSERT INTO cowatch_episode
                      (cowatch_title_id, season_number, episode_number, cumulative_number)
                  VALUES (?, 1, 1, 1)
                  """,
                  title))
          .as("옛 어드민 INSERT 모양 — 원래 번호·자동 번호 없이 출처 기본값 TMDB")
          .isEqualTo(violation(CHECK, ORIGIN_CHECK));
      assertThat(attemptOrigin(title, 2, numbers(1, 2, null, null), "TMDB", 1500, "TMDB", false))
          .as("TMDB 회차인데 자동 번호 없음")
          .isEqualTo(violation(CHECK, ORIGIN_CHECK));
      assertThat(attemptOrigin(title, 3, numbers(1, null, 1, 3), "TMDB", 1500, "TMDB", false))
          .as("TMDB 원래 화만 없음")
          .isEqualTo(violation(CHECK, ORIGIN_CHECK));
      assertThat(attemptOrigin(title, 4, MANUALLY_ADDED, "TMDB", 1500, "MANUAL", false))
          .as("직접 추가인데 번호 출처 TMDB")
          .isEqualTo(violation(CHECK, ORIGIN_CHECK));
      assertThat(attemptOrigin(title, 5, MANUALLY_ADDED, "MANUAL", 1500, "TMDB", false))
          .as("직접 추가인데 러닝타임 출처 TMDB")
          .isEqualTo(violation(CHECK, ORIGIN_CHECK));
      assertThat(attemptOrigin(title, 6, MANUALLY_ADDED, "MANUAL", null, null, false))
          .as("직접 추가인데 러닝타임 없음")
          .isEqualTo(violation(CHECK, ORIGIN_CHECK));
      assertThat(attemptOrigin(title, 7, MANUALLY_ADDED, "MANUAL", 1500, "MANUAL", true))
          .as("직접 추가인데 TMDB에서 빠짐")
          .isEqualTo(violation(CHECK, ORIGIN_CHECK));
    }

    @Test
    @DisplayName("#70 — TMDB 회차(자동 번호를 따르든 직접 고쳤든)와 직접 추가한 회차 두 모양은 들어간다")
    void acceptsTwoNumberOrigins() {
      long title = insertTitle(70001);

      assertThat(attemptOrigin(title, 1, numbers(1, 1, 1, 1), "TMDB", 1500, "TMDB", false))
          .as("TMDB 회차, 자동 번호를 따름")
          .isEqualTo(OK);
      assertThat(attemptOrigin(title, 2, numbers(1, 29, 1, 29), "MANUAL", null, null, false))
          .as("TMDB 회차, 같이보기 번호를 직접 고침(원래 번호와 다름)")
          .isEqualTo(OK);
      assertThat(attemptOrigin(title, 3, numbers(1, 3, 1, 3), "TMDB", 1500, "MANUAL", true))
          .as("TMDB 회차, 수동 러닝타임·TMDB에서 빠짐")
          .isEqualTo(OK);
      assertThat(attemptOrigin(title, 4, MANUALLY_ADDED, "MANUAL", 1500, "MANUAL", false))
          .as("직접 추가한 회차")
          .isEqualTo(OK);
    }

    @Test
    @DisplayName("#71 — 지우지 않은 TMDB 회차끼리 TMDB 원래 번호가 같으면 막고, 지운 회차·다른 작품·직접 추가한 회차(NULL)와는 겹쳐도 된다")
    void tmdbNumberIsUniqueAmongLiveTmdbEpisodes() {
      long title = insertTitle(71001);
      long other = insertTitle(71002);
      long first = insertEpisode(title, 1, 1, 1);

      assertThat(attemptOrigin(title, 2, numbers(1, 1, 1, 2), "MANUAL", null, null, false))
          .as("같이보기 번호는 달라도 TMDB 1시즌 1화가 둘")
          .isEqualTo(violation(UNIQUE, TMDB_KEY));
      assertThat(attempt(episodeInsert(other, 1, 1, 1))).as("다른 작품").isEqualTo(OK);

      jdbc.sql("UPDATE cowatch_episode SET deleted_at = now() WHERE id = ?").param(first).update();
      assertThat(attemptOrigin(title, 3, numbers(1, 1, 1, 3), "MANUAL", null, null, false))
          .as("작품과 함께 지운 회차와 같은 원래 번호")
          .isEqualTo(OK);

      assertThat(attemptOrigin(title, 4, MANUALLY_ADDED, "MANUAL", 1500, "MANUAL", false))
          .isEqualTo(OK);
      assertThat(attemptOrigin(title, 5, MANUALLY_ADDED, "MANUAL", 1500, "MANUAL", false))
          .as("직접 추가한 회차 여럿")
          .isEqualTo(OK);
    }

    @Test
    @DisplayName("#72 — 에피소드 그룹 ID와 이름은 둘 다 있거나 둘 다 없다")
    void episodeGroupIdAndNameComeInPairs() {
      long title = insertTitle(72001);
      String update =
          "UPDATE cowatch_title SET tmdb_episode_group_id = ?, tmdb_episode_group_name = ? WHERE id = ?";

      assertThat(attempt(update, "679231eba8ce3489ceb57efc", null, title))
          .as("ID만")
          .isEqualTo(violation(CHECK, GROUP_PAIR_CHECK));
      assertThat(attempt(update, null, "Seasons", title))
          .as("이름만")
          .isEqualTo(violation(CHECK, GROUP_PAIR_CHECK));
      assertThat(attempt(update, "679231eba8ce3489ceb57efc", "Seasons", title))
          .as("둘 다")
          .isEqualTo(OK);
      assertThat(attempt(update, null, null, title)).as("둘 다 비움").isEqualTo(OK);
    }

    @Test
    @DisplayName("#73 — (시즌, 화) 검사를 미루면 두 회차 번호를 두 문장으로 맞바꿀 수 있고, 미루지 않으면 첫 문장에서 막는다")
    void deferredSeasonEpisodeSwap() {
      long title = insertTitle(73001);
      long first = insertEpisode(title, 1, 1, 1);
      long second = insertEpisode(title, 1, 2, 2);
      String renumber = "UPDATE cowatch_episode SET episode_number = ? WHERE id = ?";

      assertThat(attempt(renumber, 2, first))
          .isEqualTo(violation(UNIQUE, "cowatch_episode_season_episode_key"));

      jdbc.sql("SET CONSTRAINTS cowatch_episode_season_episode_key DEFERRED").update();
      jdbc.sql(renumber).params(2, first).update();
      jdbc.sql(renumber).params(1, second).update();
      assertThat(attempt("SET CONSTRAINTS cowatch_episode_season_episode_key IMMEDIATE"))
          .isEqualTo(OK);
      assertThat(
              jdbc.sql(
                      """
                      SELECT format('%s:%s tmdb %s:%s', season_number, episode_number,
                                    tmdb_season_number, tmdb_episode_number)
                        FROM cowatch_episode WHERE cowatch_title_id = ? ORDER BY id
                      """)
                  .param(title)
                  .query(String.class)
                  .list())
          .as("같이보기 번호만 바뀌고 TMDB 원래 번호는 그대로")
          .containsExactly("1:2 tmdb 1:1", "1:1 tmdb 1:2");
    }

    @Test
    @DisplayName("#74 — 직접 추가한 회차를 지울 때 deleted_at만 채우면 같은 번호를 다시 못 쓰고, 화·통산 번호를 -id로 비키면 쓴다")
    void deletedManualEpisodeStepsAsideWithNegativeId() {
      long title = insertTitle(74001);
      long added =
          jdbc.sql(manualEpisodeInsert() + " RETURNING id")
              .params(title, 2, 11, 39)
              .query(Long.class)
              .single();

      jdbc.sql("UPDATE cowatch_episode SET deleted_at = now() WHERE id = ?").param(added).update();
      assertThat(attempt(manualEpisodeInsert(), title, 2, 11, 40))
          .as("지운 행도 (시즌, 화)를 차지한다")
          .isEqualTo(violation(UNIQUE, "cowatch_episode_season_episode_key"));

      jdbc.sql(
              "UPDATE cowatch_episode SET episode_number = -id, cumulative_number = -id WHERE id = ?")
          .param(added)
          .update();
      assertThat(attempt(manualEpisodeInsert(), title, 2, 11, 39))
          .as("비켜 둔 뒤 같은 (시즌, 화)·통산 번호")
          .isEqualTo(OK);
    }

    /** TMDB 원래 시즌·화, 자동 시즌·화. */
    private static Integer[] numbers(
        Integer tmdbSeason, Integer tmdbEpisode, Integer autoSeason, Integer autoEpisode) {
      return new Integer[] {tmdbSeason, tmdbEpisode, autoSeason, autoEpisode};
    }

    /** 1시즌 {@code number}화(통산 번호도 {@code number})를 번호 칸·출처 칸을 지정해 넣는다. */
    private SqlOutcome attemptOrigin(
        long titleId,
        int number,
        Integer[] numbers,
        String numberSource,
        Integer runtimeSec,
        String runtimeSource,
        boolean tmdbMissing) {
      return attempt(
          """
          INSERT INTO cowatch_episode
              (cowatch_title_id, season_number, episode_number, cumulative_number,
               tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number,
               number_source, runtime_sec, runtime_source, tmdb_missing)
          VALUES (?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
          """,
          titleId,
          number,
          number,
          numbers[0],
          numbers[1],
          numbers[2],
          numbers[3],
          numberSource,
          runtimeSec,
          runtimeSource,
          tmdbMissing);
    }

    /** 직접 추가한 회차 — 작품·시즌·화·통산 번호 순 인자, 러닝타임 1,500초. */
    private static String manualEpisodeInsert() {
      return """
          INSERT INTO cowatch_episode
              (cowatch_title_id, season_number, episode_number, cumulative_number,
               number_source, runtime_sec, runtime_source)
          VALUES (?, ?, ?, ?, 'MANUAL', 1500, 'MANUAL')
          """;
    }
  }

  @Nested
  @DisplayName("기본값")
  class Defaults {

    @Test
    @DisplayName(
        "#15 — 필수 칸만 넣으면 불리언은 false, 건너뛴 수 0, 남은 ID 빈 배열, 종류 TV, 그룹 칸 NULL, 번호 출처 TMDB, 시각이 채워지고"
            + " 명시한 id 17이 그대로다")
    void minimalInsertFillsDefaults() {
      jdbc.sql("INSERT INTO cowatch_title (id, tmdb_id) VALUES (17, 15001)").update();
      long source =
          jdbc.sql(
                  """
                  INSERT INTO cowatch_netflix_title
                      (cowatch_title_id, netflix_title_id, found_by, attach_order)
                  VALUES (17, 80015001, 'MANUAL', 1) RETURNING id
                  """)
              .query(Long.class)
              .single();
      long episode =
          jdbc.sql(
                  """
                  INSERT INTO cowatch_episode
                      (cowatch_title_id, season_number, episode_number, cumulative_number, air_date,
                       tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number)
                  VALUES (17, 1, 1, 1, NULL, 1, 1, 1, 1) RETURNING id
                  """)
              .query(Long.class)
              .single();

      assertThat(
              row(
                  """
                  SELECT id, published, upcoming_skipped, kind,
                         tmdb_episode_group_id, tmdb_episode_group_name,
                         created_at IS NOT NULL AS created, updated_at IS NOT NULL AS updated,
                         deleted_at IS NULL AS live
                    FROM cowatch_title WHERE id = 17
                  """))
          .containsEntry("id", 17L)
          .containsEntry("published", false)
          .containsEntry("upcoming_skipped", 0)
          .containsEntry("kind", "TV")
          .containsEntry("tmdb_episode_group_id", null)
          .containsEntry("tmdb_episode_group_name", null)
          .containsEntry("created", true)
          .containsEntry("updated", true)
          .containsEntry("live", true);
      assertThat(
              row(
                  """
                  SELECT title_mismatch, cardinality(leftover_video_ids) AS leftover,
                         created_at IS NOT NULL AS created
                    FROM cowatch_netflix_title WHERE id = ?
                  """,
                  source))
          .containsEntry("title_mismatch", false)
          .containsEntry("leftover", 0)
          .containsEntry("created", true);
      assertThat(
              row(
                  """
                  SELECT tmdb_missing, air_date, number_source,
                         created_at IS NOT NULL AS created, updated_at IS NOT NULL AS updated
                    FROM cowatch_episode WHERE id = ?
                  """,
                  episode))
          .containsEntry("tmdb_missing", false)
          .containsEntry("number_source", "TMDB")
          .containsEntry("air_date", null)
          .containsEntry("created", true)
          .containsEntry("updated", true);
    }
  }

  private SqlOutcome attempt(String sql, Object... args) {
    return SqlOutcome.inSavepoint(template, sql, args);
  }

  private long insertTitle(long tmdbId) {
    return jdbc.sql("INSERT INTO cowatch_title (tmdb_id) VALUES (?) RETURNING id")
        .param(tmdbId)
        .query(Long.class)
        .single();
  }

  private long attachNetflixTitle(long titleId, long netflixTitleId) {
    return jdbc.sql(attachInsert()).params(titleId, netflixTitleId).query(Long.class).single();
  }

  private SqlOutcome attemptAttach(long titleId, long netflixTitleId) {
    return attempt(attachInsert(), titleId, netflixTitleId);
  }

  private static String attachInsert() {
    return """
        INSERT INTO cowatch_netflix_title
            (cowatch_title_id, netflix_title_id, found_by, attach_order)
        VALUES (?, ?, 'MANUAL', 1) RETURNING id
        """;
  }

  private long insertEpisode(long titleId, int season, int episode, int cumulative) {
    return jdbc.sql(
            """
            INSERT INTO cowatch_episode
                (cowatch_title_id, season_number, episode_number, cumulative_number,
                 tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id
            """)
        .params(titleId, season, episode, cumulative, season, episode, season, episode)
        .query(Long.class)
        .single();
  }

  /** 세이브포인트 시도용 — 값이 SQL에 들어가는 {@link #insertEpisode}. */
  private static String episodeInsert(long titleId, int season, int episode, int cumulative) {
    return """
        INSERT INTO cowatch_episode
            (cowatch_title_id, season_number, episode_number, cumulative_number,
             tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number)
        VALUES (%1$d, %2$d, %3$d, %4$d, %2$d, %3$d, %2$d, %3$d)
        """
        .formatted(titleId, season, episode, cumulative);
  }

  /** 1시즌 {@code number}화를 {@code source} 출처 AUTO 링크로 넣는다. */
  private long insertLinkedEpisode(long titleId, int number, long videoId, long source) {
    return jdbc.sql(linkedEpisodeInsert() + " RETURNING id")
        .params(titleId, number, number, number, number, videoId, source)
        .query(Long.class)
        .single();
  }

  private SqlOutcome attemptLinkedEpisode(long titleId, int number, long videoId, long source) {
    return attempt(linkedEpisodeInsert(), titleId, number, number, number, number, videoId, source);
  }

  private static String linkedEpisodeInsert() {
    return """
        INSERT INTO cowatch_episode
            (cowatch_title_id, season_number, episode_number, cumulative_number,
             tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number,
             netflix_video_id, netflix_title_ref, link_source)
        VALUES (?, 1, ?, ?, 1, ?, 1, ?, ?, ?, 'AUTO')
        """;
  }

  /** 1시즌 {@code number}화를 링크 칸 네 개를 지정해 넣는다. */
  private SqlOutcome attemptLinkColumns(
      long titleId, int number, Long videoId, Long source, String linkSource, Long goneVideoId) {
    return attempt(
        """
        INSERT INTO cowatch_episode
            (cowatch_title_id, season_number, episode_number, cumulative_number,
             tmdb_season_number, tmdb_episode_number, auto_season_number, auto_episode_number,
             netflix_video_id, netflix_title_ref, link_source, gone_video_id)
        VALUES (?, 1, ?, ?, 1, ?, 1, ?, ?, ?, ?, ?)
        """,
        titleId,
        number,
        number,
        number,
        number,
        videoId,
        source,
        linkSource,
        goneVideoId);
  }

  private static String linkUpdate() {
    return """
        UPDATE cowatch_episode
           SET netflix_video_id = ?, netflix_title_ref = ?, link_source = 'AUTO'
         WHERE id = ?
        """;
  }

  private static String unlinkUpdate() {
    return """
        UPDATE cowatch_episode
           SET netflix_video_id = NULL, netflix_title_ref = NULL, link_source = NULL
         WHERE id = ?
        """;
  }

  private void setCumulative(long episodeId, int cumulative) {
    jdbc.sql("UPDATE cowatch_episode SET cumulative_number = ? WHERE id = ?")
        .params(cumulative, episodeId)
        .update();
  }

  private void setEpisodeId(long episodeId, Long ourEpisodeId) {
    jdbc.sql("UPDATE cowatch_episode SET episode_id = ? WHERE id = ?")
        .params(ourEpisodeId, episodeId)
        .update();
  }

  private Map<String, Object> row(String sql, Object... args) {
    List<Map<String, Object>> rows = jdbc.sql(sql).params(args).query().listOfRows();
    assertThat(rows).hasSize(1);
    return rows.getFirst();
  }
}
