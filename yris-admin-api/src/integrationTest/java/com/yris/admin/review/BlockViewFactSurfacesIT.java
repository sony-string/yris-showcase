package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.overview.OverviewFixtures;
import com.yris.admin.review.FactFixtures.Fact;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 블록 뷰·대기 명령 표면이 사실 목록과 잇는 자리 — 다시 만들어질 예정 표시, 대기 명령 행의 사실 좌표·소화 실패, 삭제 단위 이름표, 블록 뷰 원천 사실 고치기의 항목
 * 지문.
 *
 * <p>모두 실제 계약 뷰 위에서 본다. 이름표와 사실 좌표는 사실 목록의 대기 표시와 같은 판정이어야 하고, 지문은 사실 목록이 내주는 값과 같아야 한다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class BlockViewFactSurfacesIT {

  private static final long ANIME_ID = 37L;
  private static final String TIMELINE = "timeline";
  private static final String KEY = "37:timeline:siege";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    ReviewFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("다시 만들어질 예정 표시")
  class RebuildPending {

    /** 케이스 35. */
    @Test
    @DisplayName("기록 행이 있는 뷰는 목록·상세에 참과 기록 시각이, 없는 뷰는 거짓과 null이 실린다")
    void listAndDetailCarryTheFlag() {
      for (String lang : List.of("en", "ko")) {
        ReviewFixtures.view(ANIME_ID, 5, lang, TIMELINE).status("validated").insert(guideGen());
        ReviewFixtures.view(ANIME_ID, 5, lang, "clue-board").status("validated").insert(guideGen());
        FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 5, lang, TIMELINE);
      }

      for (String lang : List.of("en", "ko")) {
        MvcTestResult list = get("/v1/anime/%d/views?boundary=5&lang=%s".formatted(ANIME_ID, lang));
        assertThat(list)
            .bodyJson()
            .extractingPath("$.items[?(@.blockType == 'timeline')].rebuildPending")
            .isEqualTo(List.of(true));
        assertThat(list)
            .bodyJson()
            .extractingPath("$.items[?(@.blockType == 'timeline')].rebuildPendingAt")
            .isEqualTo(List.of("2026-10-20T03:00:00Z"));
        assertThat(list)
            .bodyJson()
            .extractingPath("$.items[?(@.blockType == 'clue-board')].rebuildPending")
            .isEqualTo(List.of(false));
        assertThat(list)
            .bodyJson()
            .extractingPath("$.items[?(@.blockType == 'clue-board')].rebuildPendingAt")
            .asList()
            .containsExactly((Object) null);
        assertThat(get("/v1/views/%d:5:%s:timeline".formatted(ANIME_ID, lang)))
            .bodyJson()
            .isLenientlyEqualTo(
                "{\"rebuildPending\": true, \"rebuildPendingAt\": \"2026-10-20T03:00:00Z\"}");
        assertThat(get("/v1/views/%d:5:%s:clue-board".formatted(ANIME_ID, lang)))
            .bodyJson()
            .isLenientlyEqualTo("{\"rebuildPending\": false, \"rebuildPendingAt\": null}");
      }
    }
  }

  @Nested
  @DisplayName("대기 명령 행")
  class PendingCommandRows {

    /** 케이스 36·37. */
    @Test
    @DisplayName("원천 사실 명령은 행위자·사실 좌표·소화 실패를 싣고 이름표가 접기 키와 단위를 세운다, 다른 명령은 둘 다 null")
    void sourceFactCommandsCarryCoordinates() {
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          7,
          TIMELINE,
          KEY,
          "{\"timeline\": [{\"title\": \"A\", \"description\": \"a\"},"
              + " {\"title\": \"B\", \"description\": \"b\"}]}");
      String digest = FactFixtures.itemDigest(guideGen(), ANIME_ID, 7, TIMELINE, KEY, "timeline.1");
      String targetKey = FactFixtures.targetKey(ANIME_ID, 7, TIMELINE);
      UUID itemRemoval =
          FactFixtures.enqueue(
              guideGen(),
              targetKey,
              ("{\"fold_key\": \"%s\", \"remove\": true, \"episode_ordinal\": 7,"
                      + " \"fact_path\": \"timeline.1\", \"item_digest\": \"%s\"}")
                  .formatted(KEY, digest),
              "admin-other");
      FactFixtures.markDigestFailure(guideGen(), itemRemoval, "CorrectionItemStale");
      FactFixtures.enqueue(
          guideGen(),
          targetKey,
          "{\"fold_key\": \"%s\", \"remove\": true, \"episode_ordinal\": 7}".formatted(KEY),
          "admin-other");
      FactFixtures.enqueue(
          guideGen(),
          FactFixtures.targetKey(ANIME_ID, 9, TIMELINE),
          "{\"fold_key\": \"%s\", \"remove\": true}".formatted(KEY),
          "admin-other");
      FactFixtures.enqueue(
          guideGen(),
          targetKey,
          ("{\"fold_key\": \"%s\", \"episode_ordinal\": 7, \"fact_path\": \"timeline.0\","
                  + " \"item_digest\": \"%s\", \"corrected_fields\": {\"title\": \"A2\"}}")
              .formatted(
                  KEY,
                  FactFixtures.itemDigest(guideGen(), ANIME_ID, 7, TIMELINE, KEY, "timeline.0")),
          "admin-other");
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "block_regen",
          FactFixtures.targetKey(ANIME_ID, 7, TIMELINE),
          OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC));

      MvcTestResult result = get("/v1/anime/%d/pending-commands".formatted(ANIME_ID));

      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[?(@.commandId == '%s')]".formatted(itemRemoval))
          .asList()
          .singleElement()
          .satisfies(
              row ->
                  assertThat(row.toString())
                      .contains(
                          "actorName=admin-other",
                          "blockType=timeline",
                          "foldKey=" + KEY,
                          "episodeOrdinal=7",
                          "factPath=timeline.1",
                          "itemDigest=" + digest,
                          "action=remove",
                          "scope=item",
                          "kind=CorrectionItemStale"));
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[*].targetLabel")
          .asList()
          .containsExactlyInAnyOrder(
              "7화 · EN · 최근 타임라인 · %s · 항목 삭제".formatted(KEY),
              "7화 · EN · 최근 타임라인 · %s · 회차 사실 삭제".formatted(KEY),
              "9화 · EN · 최근 타임라인 · %s · 카드 삭제".formatted(KEY),
              "7화 · EN · 최근 타임라인 · %s · 원천 사실 고치기".formatted(KEY),
              "7화 · EN · 최근 타임라인");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[?(@.commandType == 'block_regen')]")
          .asList()
          .singleElement()
          .satisfies(
              row -> assertThat(row.toString()).contains("sourceFact=null", "digestFailure=null"));
    }
  }

  @Nested
  @DisplayName("블록 뷰 원천 사실 고치기의 항목 지문")
  class BlockViewDigest {

    /** 케이스 39f 앞쪽 — 원소에 출처에 없는 참조·배열 필드가 있어도 출처 필드만 견준다. */
    @Test
    @DisplayName("출처 필드가 지금 원소와 같으면 지문이 실리고, 원소의 다른 필드는 보지 않는다")
    void carriesTheDigestWhenTheSourceMatches() {
      cardView("timeline.1", "{\"title\": \"B\", \"description\": \"b\"}");
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          7,
          TIMELINE,
          KEY,
          "{\"timeline\": [{\"title\": \"A\", \"description\": \"a\"},"
              + " {\"title\": \"B\", \"description\": \"b\", \"entityId\": \"37:character:x\","
              + " \"tags\": [\"t\"]}]}");

      MvcTestResult result = correctFromView();

      assertThat(result).hasStatusOk();
      assertThat(lastCorrection())
          .contains(
              "\"item_digest\": \""
                  + FactFixtures.itemDigest(guideGen(), ANIME_ID, 7, TIMELINE, KEY, "timeline.1")
                  + "\"");
    }

    /** 케이스 38 — 출처 값이 지금 사실과 다르면 화면이 본 적 없는 값을 고치는 명령이 된다. */
    @Test
    @DisplayName("출처 값이 지금 원소와 다르면 404 fact-not-found이고 적재되지 않는다")
    void rejectsAStaleSource() {
      cardView("timeline.1", "{\"title\": \"B\", \"description\": \"b\"}");
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          7,
          TIMELINE,
          KEY,
          "{\"timeline\": [{\"title\": \"A\", \"description\": \"a\"},"
              + " {\"title\": \"B (fixed)\", \"description\": \"b\"}]}");

      assertProblem(correctFromView(), 404, "fact-not-found");
      assertThat(commandCount()).isZero();
    }

    /** 케이스 39f 뒤쪽. */
    @Test
    @DisplayName("출처 경로가 지금 사실의 항목에 없거나 사실이 없으면 404다")
    void rejectsAMissingPathOrFact() {
      cardView("timeline.1", "{\"title\": \"B\", \"description\": \"b\"}");
      assertProblem(correctFromView(), 404, "fact-not-found");

      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          7,
          TIMELINE,
          KEY,
          "{\"timeline\": [{\"title\": \"A\", \"description\": \"a\"}]}");
      assertProblem(correctFromView(), 404, "fact-not-found");
      assertThat(commandCount()).isZero();
    }

    /** 케이스 38 — 같은 키가 둘이면 어느 원소인지 정할 수 없다. */
    @Test
    @DisplayName("같은 키 사실이 그 회차에 둘이면 409 fact-ambiguous다")
    void rejectsAnAmbiguousKey() {
      cardView("timeline.1", "{\"title\": \"B\", \"description\": \"b\"}");
      String payload =
          "{\"timeline\": [{\"title\": \"A\", \"description\": \"a\"},"
              + " {\"title\": \"B\", \"description\": \"b\"}]}";
      FactFixtures.insertActiveFacts(
          guideGen(), ANIME_ID, 7, TIMELINE, List.of(Fact.of(KEY, payload), Fact.of(KEY, payload)));

      assertProblem(correctFromView(), 409, "fact-ambiguous");
      assertThat(commandCount()).isZero();
    }

    private void cardView(String factPath, String sourceFields) {
      ReviewFixtures.view(ANIME_ID, 9, "en", TIMELINE)
          .status("validated")
          .payload("{\"timeline\": [{\"title\": \"B\", \"description\": \"b\"}]}")
          .cardTargets(
              """
              [{"view_path": "timeline.0", "fold_key": "%s", "fact_path": "%s",
                "episode_ordinal": 7, "editable_fields": ["title", "description"]}]
              """
                  .formatted(KEY, factPath))
          .insert(guideGen());
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          9,
          "en",
          TIMELINE,
          "timeline.0",
          KEY,
          factPath,
          7,
          """
          [{"fold_key": "%s", "episode_ordinal": 7, "fact_path": "%s", "fields": %s}]
          """
              .formatted(KEY, factPath, sourceFields));
    }

    private MvcTestResult correctFromView() {
      return mvc.post()
          .uri("/v1/commands")
          .contentType(MediaType.APPLICATION_JSON)
          .content(
              """
              {"commandType": "delta_correct", "targetKey": {"viewKey": "37:9:en:timeline"},
               "reason": "x", "correction": {"mode": "source", "viewPath": "timeline.0",
                                            "correctedFields": {"title": "Battle B"}}}
              """)
          .session(session())
          .exchange();
    }

    private String lastCorrection() {
      return guideGen()
          .sql(
              "SELECT correction::text FROM review_command WHERE anime_id = :animeId"
                  + " ORDER BY created_at DESC LIMIT 1")
          .param("animeId", ANIME_ID)
          .query(String.class)
          .single();
    }
  }

  private void assertProblem(MvcTestResult result, int status, String slug) {
    assertThat(result).hasStatus(status);
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo(slug);
  }

  private long commandCount() {
    return guideGen()
        .sql("SELECT count(*) FROM review_command WHERE anime_id = :animeId")
        .param("animeId", ANIME_ID)
        .query(Long.class)
        .single();
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
