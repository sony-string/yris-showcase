package com.yris.admin.publish;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.blocklayout.BlockLayoutFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 작품 목록 강조를 실제 core 스키마 위에서 HTTP로 돌린다.
 *
 * <p>바디의 키 누락과 {@code null}이 다른 결과가 되는 것은 JSON 바인딩부터 저장까지 한 길로 가야 확인되고, «강조 칸 하나만 바뀐다»는 실제 행이 있어야
 * 확인된다. 칸 자체는 core-api 마이그레이션이 만들고, 형제 폴더에 아직 없으면 테스트 설정이 같은 정의로 세운다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class ListBadgeIT {

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("coreDataSource")
  private DataSource coreDataSource;

  @AfterEach
  void clear() {
    new DatabaseCleaner(new JdbcTemplate(coreDataSource)).clear();
  }

  @Test
  @DisplayName("켜고, 바꾸고, 끈다 — 응답·DB·공개 축 조회가 같은 값을 말한다")
  void turnsOnSwitchesAndTurnsOff() {
    long animeId = openedAnime();
    assertThat(storedBadge(animeId)).as("기존 작품은 강조 없이 시작한다").isNull();
    assertBadge(readVisibility(animeId), null);

    assertBadge(putListBadge(animeId, "{\"listBadge\": \"new\"}"), "new");
    assertThat(storedBadge(animeId)).isEqualTo("new");
    assertBadge(readVisibility(animeId), "new");

    assertBadge(putListBadge(animeId, "{\"listBadge\": \"update\"}"), "update");
    assertThat(storedBadge(animeId)).isEqualTo("update");
    assertBadge(readVisibility(animeId), "update");

    assertBadge(putListBadge(animeId, "{\"listBadge\": null}"), null);
    assertThat(storedBadge(animeId)).isNull();
    assertBadge(readVisibility(animeId), null);
  }

  @Test
  @DisplayName("같은 값으로 다시 보내도 결과가 같다")
  void isIdempotent() {
    long animeId = openedAnime();

    assertBadge(putListBadge(animeId, "{\"listBadge\": \"update\"}"), "update");
    assertBadge(putListBadge(animeId, "{\"listBadge\": \"update\"}"), "update");
    assertThat(storedBadge(animeId)).isEqualTo("update");

    assertBadge(putListBadge(animeId, "{\"listBadge\": null}"), null);
    assertBadge(putListBadge(animeId, "{\"listBadge\": null}"), null);
    assertThat(storedBadge(animeId)).isNull();
  }

  @Test
  @DisplayName("닫힌 작품에도 켜지고 공개 상태는 닫힌 채다")
  void allowedOnClosedAnime() {
    long animeId = BlockLayoutFixtures.insertAnime(core());

    assertBadge(putListBadge(animeId, "{\"listBadge\": \"new\"}"), "new");

    assertThat(storedBadge(animeId)).isEqualTo("new");
    assertThat(readVisibility(animeId)).bodyJson().extractingPath("$.status").isEqualTo("closed");
  }

  /** 작품 행의 다른 칸 전부와 그 작품의 회차 공개 상태를 앞뒤로 대조한다. 칸이 늘어도 대조에서 빠지지 않게 행 전체를 JSON으로 읽는다. */
  @Test
  @DisplayName("강조 칸 말고는 작품 행도 회차도 바뀌지 않는다")
  void touchesNothingElse() {
    long animeId = openedAnime();
    long hidden = episodeIdOf(animeId, 2);
    core()
        .sql("UPDATE episode SET publish_status = 'closed' WHERE id = :e")
        .param("e", hidden)
        .update();
    core()
        .sql("UPDATE anime SET cover_asset_key = 'covers/a.jpg', total_episodes = 3 WHERE id = :a")
        .param("a", animeId)
        .update();
    String rowBefore = animeRowWithoutBadge(animeId);
    List<String> episodesBefore = episodeStatuses(animeId);

    putListBadge(animeId, "{\"listBadge\": \"new\"}");
    putListBadge(animeId, "{\"listBadge\": \"update\"}");
    putListBadge(animeId, "{\"listBadge\": null}");
    putListBadge(animeId, "{\"listBadge\": \"new\"}");

    assertThat(animeRowWithoutBadge(animeId)).isEqualTo(rowBefore);
    assertThat(episodeStatuses(animeId))
        .isEqualTo(episodesBefore)
        .containsExactly("opened", "closed", "opened");
  }

  @Test
  @DisplayName("키가 없으면 400 invalid-request이고 켜 둔 값이 그대로다")
  void missingKeyIsRejected() {
    long animeId = openedAnime();
    putListBadge(animeId, "{\"listBadge\": \"update\"}");

    assertRejected(putListBadge(animeId, "{}"), HttpStatus.BAD_REQUEST, "invalid-request");
    assertRejected(
        putListBadge(animeId, "{\"listbadge\": null}"), HttpStatus.BAD_REQUEST, "invalid-request");

    assertThat(storedBadge(animeId)).as("키 누락이 끄기로 저장되지 않는다").isEqualTo("update");
  }

  @Test
  @DisplayName("어휘 밖 값은 400 invalid-request이고 DB에 닿지 않는다")
  void outOfVocabularyIsRejected() {
    long animeId = openedAnime();
    putListBadge(animeId, "{\"listBadge\": \"new\"}");

    for (String body :
        List.of(
            "{\"listBadge\": \"NEW\"}",
            "{\"listBadge\": \"\"}",
            "{\"listBadge\": \"none\"}",
            "{\"listBadge\": 1}",
            "{\"listBadge\": [\"new\"]}")) {
      assertRejected(putListBadge(animeId, body), HttpStatus.BAD_REQUEST, "invalid-request");
    }

    assertThat(storedBadge(animeId)).isEqualTo("new");
  }

  @Test
  @DisplayName("없는 작품은 404 anime-not-found다")
  void unknownAnimeIsNotFound() {
    long animeId = openedAnime();
    long unknown = animeId + 1000;

    assertRejected(
        putListBadge(unknown, "{\"listBadge\": \"new\"}"), HttpStatus.NOT_FOUND, "anime-not-found");
    assertRejected(
        putListBadge(unknown, "{\"listBadge\": null}"), HttpStatus.NOT_FOUND, "anime-not-found");
  }

  /** 시험 DB의 칸이 공통 계약의 정의와 같은지 본다 — 형제 core-api 원본이든 테스트 설정의 대체 정의든 같은 결과여야 한다. */
  @Test
  @DisplayName("DB 칸은 TEXT·NULL 허용·기본값 없음이고 CHECK가 어휘 밖 값을 막는다")
  void columnMatchesTheContractDefinition() {
    Map<String, Object> column =
        core()
            .sql(
                """
                SELECT data_type, is_nullable, column_default
                  FROM information_schema.columns
                 WHERE table_schema = current_schema()
                   AND table_name = 'anime' AND column_name = 'list_badge'
                """)
            .query()
            .singleRow();
    assertThat(column)
        .containsEntry("data_type", "text")
        .containsEntry("is_nullable", "YES")
        .containsEntry("column_default", null);

    long animeId = openedAnime();
    assertThatThrownBy(
            () ->
                core()
                    .sql("UPDATE anime SET list_badge = 'NEW' WHERE id = :a")
                    .param("a", animeId)
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("anime_list_badge_domain");
  }

  private MvcTestResult putListBadge(long animeId, String body) {
    return mvc.put()
        .uri("/v1/anime/{animeId}/list-badge", animeId)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private MvcTestResult readVisibility(long animeId) {
    return mvc.get().uri("/v1/anime/{animeId}/visibility", animeId).session(session()).exchange();
  }

  private static void assertBadge(MvcTestResult result, String expected) {
    assertThat(result).hasStatusOk().bodyJson().extractingPath("$.listBadge").isEqualTo(expected);
  }

  private static void assertRejected(MvcTestResult result, HttpStatus status, String type) {
    assertThat(result).hasStatus(status).bodyJson().extractingPath("$.type").isEqualTo(type);
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  /** 공개된 작품 하나와 회차 셋. */
  private long openedAnime() {
    long animeId = BlockLayoutFixtures.insertAnime(core());
    long seasonId = BlockLayoutFixtures.insertSeason(core(), animeId, 1);
    BlockLayoutFixtures.insertEpisodes(core(), animeId, seasonId, 1, 3);
    core()
        .sql("UPDATE anime SET publish_status = 'opened' WHERE id = :a")
        .param("a", animeId)
        .update();
    return animeId;
  }

  private String storedBadge(long animeId) {
    List<String> values =
        core()
            .sql("SELECT list_badge FROM anime WHERE id = :a")
            .param("a", animeId)
            .query((rs, rowNum) -> rs.getString(1))
            .list();
    assertThat(values).as("작품 행").hasSize(1);
    return values.getFirst();
  }

  private String animeRowWithoutBadge(long animeId) {
    return core()
        .sql("SELECT (to_jsonb(a) - 'list_badge')::text FROM anime a WHERE a.id = :a")
        .param("a", animeId)
        .query(String.class)
        .single();
  }

  private List<String> episodeStatuses(long animeId) {
    return core()
        .sql("SELECT publish_status FROM episode WHERE anime_id = :a ORDER BY absolute_number")
        .param("a", animeId)
        .query(String.class)
        .list();
  }

  private long episodeIdOf(long animeId, int absoluteNumber) {
    return core()
        .sql("SELECT id FROM episode WHERE anime_id = :a AND absolute_number = :n")
        .param("a", animeId)
        .param("n", absoluteNumber)
        .query(Long.class)
        .single();
  }

  private JdbcClient core() {
    return JdbcClient.create(coreDataSource);
  }
}
