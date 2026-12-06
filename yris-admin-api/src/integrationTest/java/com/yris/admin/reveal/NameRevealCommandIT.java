package com.yris.admin.reveal;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.review.FactFixtures;
import com.yris.admin.review.ReviewFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 공개 회차 미리보기·저장·자동값 되돌리기를 <strong>실제 계약 함수 위에서</strong> 돌린다 — 결과 모양, 쓰기, 거절 갈래, 충돌의 지금 줄.
 *
 * <p>계약 함수에 넘기는 인자 JSON의 모양(키 유무)은 명령 서비스 단위 시험이 정확히 보고, 여기서는 그 인자가 실제 함수에서 뜻대로 읽히는지(값·키 없음의 결과)를
 * 본다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class NameRevealCommandIT {

  private static final long ANIME_ID = 53L;
  private static final String NAMI = "53:character:nami";
  private static final String ROSTER = "roster:nami";
  private static final String BASE = "/v1/anime/%d/name-reveals/".formatted(ANIME_ID);

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  void seedNami() {
    FactFixtures.insertEntity(guideGen(), ANIME_ID, NAMI, "character");
    NameRevealFixtures.insertGlossary(guideGen(), ANIME_ID, NAMI, "Nami", "나미", 1);
    NameRevealFixtures.policy(ANIME_ID, NAMI)
        .surfaces("Nami")
        .source("registry")
        .basis("registry")
        .group(NAMI, "registry")
        .revealStart(5)
        .insert(guideGen());
    NameRevealFixtures.policy(ANIME_ID, ROSTER)
        .surfaces("나미", "Nami")
        .source("roster")
        .basis("link")
        .group(NAMI, "roster")
        .revealStart(5)
        .insert(guideGen());
  }

  @AfterEach
  void clearFixtures() {
    NameRevealFixtures.clear(guideGen());
    ReviewFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("미리보기·저장")
  class PreviewAndSave {

    /**
     * 케이스 13 — 5화 → 3화 앞당김 두 줄. 다시 만들어질 뷰는 가림이 풀리는 경계 3·4에서 그 이름을 가린 기록이 있는 판뿐이고, 언어별로 따로 센다. 경계
     * 1·2·5의 판은 구간 밖이다.
     */
    @Test
    @DisplayName("앞당김 두 줄 — 줄별 방향·구간, 상태별 뷰 수·사람 수정·풀림 수, 아무것도 쓰지 않는다")
    void previewCountsViewsWithoutWriting() {
      for (int boundary : List.of(1, 2, 5)) {
        ReviewFixtures.view(ANIME_ID, boundary, "en", "episode-summary")
            .masking(1, List.of("Nami"))
            .insert(guideGen());
      }
      ReviewFixtures.view(ANIME_ID, 3, "en", "episode-summary")
          .status(ReviewFixtures.APPROVED)
          .masking(1, List.of("Nami"))
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "episode-summary")
          .status(ReviewFixtures.PUBLISHED)
          .masking(1, List.of("나미"))
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 4, "en", "episode-summary")
          .masking(1, List.of("Nami"))
          .adminEdited()
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 4, "ko", "episode-summary")
          .status(ReviewFixtures.HIDDEN)
          .masking(1, List.of("나미"))
          .insert(guideGen());

      JsonNode result =
          body(
              send(
                  "POST",
                  "preview",
                  "{\"rows\": [%s, %s]}"
                      .formatted(change(NAMI, 5, "registry", 3), change(ROSTER, 5, "link", 3))));

      assertThat(result.get("rows").size()).isEqualTo(2);
      for (JsonNode row : result.get("rows")) {
        assertThat(row.get("before").intValue()).isEqualTo(5);
        assertThat(row.get("after").intValue()).isEqualTo(3);
        assertThat(row.get("direction").asString()).isEqualTo("unmask");
        assertThat(row.get("rangeFrom").intValue()).isEqualTo(3);
        assertThat(row.get("rangeTo").intValue()).isEqualTo(4);
      }
      assertThat(objectMapper.convertValue(result.get("views"), Map.class))
          .isEqualTo(
              Map.of(
                  "total", 4,
                  "approved", 1,
                  "published", 1,
                  "hidden", 1,
                  "other", 1,
                  "adminEdited", 1,
                  "mask", 0,
                  "unmask", 4));
      assertThat(result.get("changeIds").size()).isZero();
      assertThat(countOf("name_reveal_change")).isZero();
      assertThat(countOf("name_reveal_rebuild_pending")).isZero();
      assertThat(revealStarts()).containsExactly(5, 5);
    }

    /** 케이스 14 — 묶음 두 줄을 같은 값으로. 변경 기록은 줄마다 한 행이고 행위자는 세션 계정이다. */
    @Test
    @DisplayName("나미·Nami 5 → 3 일괄 저장 — 변경 번호 둘, 행위자는 세션 계정, 근거는 수기 고정")
    void savesGroupWithSessionActor() {
      JsonNode result =
          body(
              send(
                  "PUT",
                  "",
                  "{\"rows\": [%s, %s], \"reason\": \"  3화에 이름이 불린다  \"}"
                      .formatted(change(NAMI, 5, "registry", 3), change(ROSTER, 5, "link", 3))));

      assertThat(result.get("changeIds").size()).isEqualTo(2);
      assertThat(revealStarts()).containsExactly(3, 3);
      assertThat(
              guideGen()
                  .sql(
                      "SELECT DISTINCT actor_name || '/' || reason || '/' || after_basis"
                          + " FROM name_reveal_change WHERE anime_id = :animeId")
                  .param("animeId", ANIME_ID)
                  .query(String.class)
                  .list())
          .containsExactly(AdminSessionTestSupport.ACCOUNT_ID + "/3화에 이름이 불린다/manual");
      JsonNode rows = detail().get("rows");
      assertThat(rows.get(0).get("pinned").booleanValue()).isTrue();
      assertThat(rows.get(0).get("lastHumanActor").asString())
          .isEqualTo(AdminSessionTestSupport.ACCOUNT_ID);
    }

    /** 케이스 15 — 같은 묶음이라도 줄마다 다른 값을 저장한다. */
    @Test
    @DisplayName("네 줄 중 세 줄 1화·한 줄 2화 — 줄마다 값이 들어간다")
    void savesPerRowValues() {
      NameRevealFixtures.policy(ANIME_ID, "alias:nami-swan")
          .surfaces("Nami-swan")
          .group(NAMI, "alias")
          .revealStart(5)
          .insert(guideGen());
      NameRevealFixtures.policy(ANIME_ID, "alias:cat-burglar")
          .surfaces("Cat Burglar")
          .group(NAMI, "alias")
          .revealStart(5)
          .insert(guideGen());

      assertThat(
              send(
                  "PUT",
                  "",
                  "{\"rows\": [%s, %s, %s, %s], \"reason\": \"표기별\"}"
                      .formatted(
                          change(NAMI, 5, "registry", 1),
                          change(ROSTER, 5, "link", 1),
                          change("alias:nami-swan", 5, "subtitle", 1),
                          change("alias:cat-burglar", 5, "subtitle", 2))))
          .hasStatusOk();

      assertThat(revealStartsByKey())
          .containsExactlyInAnyOrderEntriesOf(
              Map.of(NAMI, 1, ROSTER, 1, "alias:nami-swan", 1, "alias:cat-burglar", 2));
    }

    /** 케이스 16·17 — 키가 있고 값이 비면 끝까지 가림, 바꾸지 않는 줄은 키가 없어 그대로다. */
    @Test
    @DisplayName("revealStart null은 끝까지 가림으로 저장되고, change false 줄은 값·근거가 그대로다")
    void savesMaskToEndAndLeavesUnchangedRows() {
      JsonNode result =
          body(
              send(
                  "PUT",
                  "",
                  "{\"rows\": [%s, %s], \"reason\": \"끝까지 가림\"}"
                      .formatted(change(NAMI, 5, "registry", null), keep(ROSTER, 5, "link"))));

      assertThat(result.get("rows").size()).as("바꾼 줄만 결과에 실린다").isEqualTo(1);
      assertThat(result.get("rows").get(0).get("after").isNull()).isTrue();
      assertThat(result.get("rows").get(0).get("direction").asString()).isEqualTo("mask");
      assertThat(revealStartsByKey()).containsEntry(ROSTER, 5);
      assertThat(
              guideGen()
                  .sql(
                      "SELECT reveal_start IS NULL AND reveal_basis = 'manual'"
                          + " FROM name_exposure_policy WHERE anime_id = :animeId AND name_key = :key")
                  .param("animeId", ANIME_ID)
                  .param("key", NAMI)
                  .query(Boolean.class)
                  .single())
          .isTrue();
      assertThat(
              guideGen()
                  .sql(
                      "SELECT reveal_basis FROM name_exposure_policy"
                          + " WHERE anime_id = :animeId AND name_key = :key")
                  .param("animeId", ANIME_ID)
                  .param("key", ROSTER)
                  .query(String.class)
                  .single())
          .isEqualTo("link");
    }

    /** 케이스 18 — 형식 위반은 함수를 부르지 않는다(쓰기 0으로 본다 — 호출 0은 서비스 단위 시험이 본다). */
    @Test
    @DisplayName(
        "사유 없음·1,001자·rows 빈·nameKey 중복·revealStart 0·change 0개·seenBasis 모름은 400 invalid-request")
    void rejectsMalformedBodies() {
      String good = change(NAMI, 5, "registry", 3);
      List<String> bodies =
          List.of(
              "{\"rows\": [%s]}".formatted(good),
              "{\"rows\": [%s], \"reason\": \"   \"}".formatted(good),
              "{\"rows\": [%s], \"reason\": \"%s\"}".formatted(good, "가".repeat(1_001)),
              "{\"rows\": [], \"reason\": \"r\"}",
              "{\"rows\": [%s, %s], \"reason\": \"r\"}".formatted(good, good),
              "{\"rows\": [%s], \"reason\": \"r\"}".formatted(change(NAMI, 5, "registry", 0)),
              "{\"rows\": [%s], \"reason\": \"r\"}".formatted(keep(NAMI, 5, "registry")),
              "{\"rows\": [%s], \"reason\": \"r\"}".formatted(change(NAMI, 5, "guess", 3)),
              "{\"rows\": [{\"seenRevealStart\": 5, \"change\": true}], \"reason\": \"r\"}");
      for (String body : bodies) {
        assertThat(send("PUT", "", body))
            .as(body.length() > 120 ? body.substring(0, 120) : body)
            .hasStatus(400)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-request");
      }
      assertThat(
              send(
                  "PUT",
                  "",
                  "{\"rows\": [%s, %s], \"reason\": \"%s\"}"
                      .formatted(good, keep(ROSTER, 5, "link"), "가".repeat(1_000))))
          .as("1,000자는 받는다")
          .hasStatusOk();
      assertThat(countOf("name_reveal_change")).as("400 아홉은 아무것도 쓰지 않았다").isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("충돌")
  class Conflict {

    /**
     * 케이스 19 — 다른 어드민이 먼저 저장했다. 열 때 본 값으로 보낸 저장·미리보기는 409와 지금 줄(새 값)을 받고, 아무것도 쓰지 않는다. 그 줄의 값으로 다시
     * 보내면 저장된다.
     */
    @Test
    @DisplayName("다른 저장 뒤 저장·미리보기 — 409 reveal-conflict와 지금 줄, 쓰기 0, 지금 값으로 다시 저장하면 200")
    void conflictCarriesCurrentRows() {
      String stale =
          "{\"rows\": [%s, %s], \"reason\": \"늦은 저장\"}"
              .formatted(change(NAMI, 5, "registry", 2), change(ROSTER, 5, "link", 2));
      assertThat(
              send(
                  "PUT",
                  "",
                  "{\"rows\": [%s, %s], \"reason\": \"먼저 저장\"}"
                      .formatted(change(NAMI, 5, "registry", 4), keep(ROSTER, 5, "link"))))
          .hasStatusOk();
      long writesBefore = countOf("name_reveal_change");

      MvcTestResult conflict = send("PUT", "", stale);
      MvcTestResult previewConflict = send("POST", "preview", stale);

      for (MvcTestResult result : List.of(conflict, previewConflict)) {
        assertThat(result)
            .bodyJson()
            .extractingPath("$.detail")
            .as("머리말·위치 줄 없이 사람이 읽는 문장만")
            .isEqualTo("열 때 본 값과 지금 값이 다르다: " + NAMI);
        assertThat(result)
            .hasStatus(409)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("reveal-conflict");
      }
      JsonNode current = json(conflict).get("rows");
      assertThat(current).isEqualTo(detail().get("rows"));
      assertThat(current).isEqualTo(json(previewConflict).get("rows"));
      assertThat(current.get(0).get("revealStart").intValue()).isEqualTo(4);
      assertThat(current.get(0).get("basis").asString()).isEqualTo("manual");
      assertThat(countOf("name_reveal_change")).isEqualTo(writesBefore);

      assertThat(
              send(
                  "PUT",
                  "",
                  "{\"rows\": [%s, %s], \"reason\": \"다시 저장\"}"
                      .formatted(change(NAMI, 4, "manual", 2), change(ROSTER, 5, "link", 2))))
          .hasStatusOk();
      assertThat(revealStarts()).containsExactly(2, 2);
    }

    /** 케이스 20 — 열 때 있던 줄이 그사이 지워졌다. 충돌을 다시 읽어 보니 줄이 없다. */
    @Test
    @DisplayName("열 때 있던 줄이 지워졌으면 404 not-found다")
    void vanishedGroupIsNotFound() {
      guideGen()
          .sql("DELETE FROM name_exposure_policy WHERE anime_id = :animeId")
          .param("animeId", ANIME_ID)
          .update();

      assertThat(
              send(
                  "PUT",
                  "",
                  "{\"rows\": [%s, %s], \"reason\": \"r\"}"
                      .formatted(change(NAMI, 5, "registry", 3), keep(ROSTER, 5, "link"))))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }
  }

  @Nested
  @DisplayName("거절·되돌리기")
  class RejectionAndRevert {

    /** 케이스 21 — 단서 레지스트리 키는 묶음 안에 있어도 공개 회차를 고칠 수 없다. */
    @Test
    @DisplayName("단서 키를 바꾸면 400 reveal-not-editable이다")
    void clueKeyIsNotEditable() {
      String clue = "53:clue:poneglyph";
      NameRevealFixtures.policy(ANIME_ID, clue)
          .surfaces("Poneglyph")
          .source("registry")
          .basis("registry")
          .group(clue, "registry")
          .revealStart(4)
          .insert(guideGen());

      assertThat(
              mvc.put()
                  .uri(BASE + NameRevealFixtures.ref(clue))
                  .session(session())
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      "{\"rows\": [%s], \"reason\": \"r\"}"
                          .formatted(change(clue, 4, "registry", 1)))
                  .exchange())
          .hasStatus(400)
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"type\": \"reveal-not-editable\", \"detail\": \"고칠 수 없는 이름이다: %s\"}"
                  .formatted(clue));
    }

    /** 케이스 22 — 고정 줄의 근거만 비운다. 값은 그대로이고 다시 만들 뷰 기록은 건드리지 않는다. */
    @Test
    @DisplayName("고정 줄 되돌리기 — 200, 근거 NULL·값 유지, 뷰 수 0·변경 번호 하나")
    void revertsPinnedRow() {
      assertThat(
              send(
                  "PUT",
                  "",
                  "{\"rows\": [%s, %s], \"reason\": \"고정\"}"
                      .formatted(change(NAMI, 5, "registry", 2), keep(ROSTER, 5, "link"))))
          .hasStatusOk();

      JsonNode result =
          body(
              send(
                  "POST",
                  "revert",
                  "{\"rows\": [%s, %s], \"reason\": \"자동값으로\"}"
                      .formatted(
                          revert(NAMI, 2, "manual", true), revert(ROSTER, 5, "link", false))));

      assertThat(result.get("changeIds").size()).isEqualTo(1);
      assertThat(result.get("rows").get(0).get("direction").asString()).isEqualTo("none");
      assertThat(result.get("views").get("total").intValue()).isZero();
      assertThat(revealStarts()).containsExactly(2, 5);
      JsonNode registry = detail().get("rows").get(0);
      assertThat(registry.get("basis").isNull()).isTrue();
      assertThat(registry.get("pinned").booleanValue()).isFalse();
    }

    /** 케이스 23 — 자막 근거 줄은 사람이 고정한 값이 아니다. */
    @Test
    @DisplayName("근거 subtitle 줄 되돌리기는 409 reveal-not-pinned다")
    void revertingUnpinnedRowIsRejected() {
      assertThat(
              send(
                  "POST",
                  "revert",
                  "{\"rows\": [%s, %s], \"reason\": \"r\"}"
                      .formatted(
                          revert(NAMI, 5, "registry", true), revert(ROSTER, 5, "link", false))))
          .hasStatus(409)
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"type\": \"reveal-not-pinned\", \"detail\": \"사람이 고정한 줄이 아니다: %s\"}"
                  .formatted(NAMI));
      assertThat(
              send(
                  "POST",
                  "revert",
                  "{\"rows\": [%s, %s], \"reason\": \"r\"}"
                      .formatted(
                          revert(NAMI, 5, "registry", false), revert(ROSTER, 5, "link", false))))
          .as("되돌릴 줄이 없으면 본문 위반")
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
    }
  }

  private static String change(String nameKey, int seen, String basis, Integer revealStart) {
    return ("{\"nameKey\": \"%s\", \"seenRevealStart\": %d, \"seenBasis\": \"%s\","
            + " \"change\": true, \"revealStart\": %s}")
        .formatted(nameKey, seen, basis, revealStart);
  }

  private static String keep(String nameKey, int seen, String basis) {
    return ("{\"nameKey\": \"%s\", \"seenRevealStart\": %d, \"seenBasis\": \"%s\","
            + " \"change\": false, \"revealStart\": 1}")
        .formatted(nameKey, seen, basis);
  }

  private static String revert(String nameKey, int seen, String basis, boolean revert) {
    return ("{\"nameKey\": \"%s\", \"seenRevealStart\": %d, \"seenBasis\": \"%s\","
            + " \"revert\": %s}")
        .formatted(nameKey, seen, basis, revert);
  }

  /** 나미 묶음에 보낸다 — {@code suffix}는 {@code preview}·{@code revert}·빈 문자열(저장). */
  private MvcTestResult send(String method, String suffix, String body) {
    String uri = BASE + NameRevealFixtures.ref(NAMI) + (suffix.isEmpty() ? "" : "/" + suffix);
    var request = "PUT".equals(method) ? mvc.put() : mvc.post();
    return request
        .uri(uri)
        .session(session())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private JsonNode detail() {
    return body(mvc.get().uri(BASE + NameRevealFixtures.ref(NAMI)).session(session()).exchange());
  }

  private JsonNode body(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return json(result);
  }

  private JsonNode json(MvcTestResult result) {
    return objectMapper.readTree(
        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
  }

  /** 나미 묶음 두 줄(레지스트리·로스터)의 공개 회차 — 이름 키 바이트 순. */
  private List<Integer> revealStarts() {
    return new ArrayList<>(
        guideGen()
            .sql(
                "SELECT reveal_start FROM name_exposure_policy"
                    + " WHERE anime_id = :animeId AND name_key IN (:nami, :roster)"
                    + " ORDER BY name_key COLLATE \"C\"")
            .param("animeId", ANIME_ID)
            .param("nami", NAMI)
            .param("roster", ROSTER)
            .query(Integer.class)
            .list());
  }

  private Map<String, Integer> revealStartsByKey() {
    Map<String, Integer> values = new HashMap<>();
    for (Map<String, Object> row :
        guideGen()
            .sql(
                "SELECT name_key, reveal_start FROM name_exposure_policy WHERE anime_id = :animeId")
            .param("animeId", ANIME_ID)
            .query()
            .listOfRows()) {
      values.put((String) row.get("name_key"), (Integer) row.get("reveal_start"));
    }
    return values;
  }

  private long countOf(String table) {
    return guideGen()
        .sql("SELECT count(*) FROM %s WHERE anime_id = :animeId".formatted(table))
        .param("animeId", ANIME_ID)
        .query(Long.class)
        .single();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
