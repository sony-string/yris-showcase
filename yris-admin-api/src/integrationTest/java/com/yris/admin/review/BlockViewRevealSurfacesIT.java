package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.reveal.NameRevealFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 블록 뷰가 공개 회차 기록과 잇는 자리 — 다시 만들어질 까닭, 다시 볼 뷰, 다시 만들어질 뷰 수.
 *
 * <p>모두 실제 계약 뷰 위에서 본다. 까닭은 사실 교정 기록과 공개 회차 기록(글자 일치 행만)의 합이고, 다시 볼 뷰는 대표 판이 사람 수정본인 뷰 가운데 공개 회차
 * 기록에 잡힌 뷰다 — 대표보다 새 판이 있다는 것만으로는 켜지 않는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class BlockViewRevealSurfacesIT {

  private static final long ANIME_ID = 55L;
  private static final String EN = "en";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    NameRevealFixtures.clear(guideGen());
    ReviewFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
  }

  /** 케이스 28 — 사실 기록만·공개 회차 일치만·둘 다·공개 회차 비일치만·없음. 언어는 따로다. */
  @Test
  @DisplayName("까닭은 fact·reveal·both, 비일치 기록만이거나 기록이 없으면 null이다 — 목록과 상세가 같다")
  void carriesRebuildPendingOrigin() {
    for (String block :
        List.of("timeline", "clue-board", "character-graph", "episode-summary", "world-memo")) {
      ReviewFixtures.view(ANIME_ID, 5, EN, block).status("validated").insert(guideGen());
    }
    ReviewFixtures.view(ANIME_ID, 5, "ko", "timeline").status("validated").insert(guideGen());
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 5, EN, "timeline");
    NameRevealFixtures.insertRevealPending(guideGen(), ANIME_ID, 5, EN, "clue-board", "Nami", true);
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 5, EN, "character-graph");
    NameRevealFixtures.insertRevealPending(
        guideGen(), ANIME_ID, 5, EN, "character-graph", "Nami", true);
    NameRevealFixtures.insertRevealPending(
        guideGen(), ANIME_ID, 5, EN, "episode-summary", "Nami", false);
    NameRevealFixtures.insertRevealPending(guideGen(), ANIME_ID, 5, "ko", "timeline", "Nami", true);

    MvcTestResult list = get("/v1/anime/%d/views?boundary=5&lang=en".formatted(ANIME_ID));

    assertOrigin(list, "timeline", true, "fact");
    assertOrigin(list, "clue-board", true, "reveal");
    assertOrigin(list, "character-graph", true, "both");
    assertOrigin(list, "episode-summary", false, null);
    assertOrigin(list, "world-memo", false, null);
    assertOrigin(
        get("/v1/anime/%d/views?boundary=5&lang=ko".formatted(ANIME_ID)),
        "timeline",
        true,
        "reveal");
    assertThat(detail(5, EN, "clue-board"))
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"rebuildPending": true, "rebuildPendingAt": "2026-10-21T03:00:00Z",
             "rebuildPendingOrigin": "reveal", "revisitView": false}
            """);
    assertThat(detail(5, EN, "character-graph"))
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"rebuildPending": true, "rebuildPendingAt": "2026-10-20T03:00:00Z",
             "rebuildPendingOrigin": "both"}
            """);
    assertThat(detail(5, EN, "episode-summary"))
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"rebuildPending": false, "rebuildPendingAt": null, "rebuildPendingOrigin": null}
            """);
  }

  /**
   * 케이스 29 — 사람 수정본 대표 + 공개 회차 일치는 참, + 둘 다(사실·공개 회차)도 참, + 사실 기록만은 거짓, + 대표보다 새 판만은 거짓, 사람 수정본이
   * 아니면 공개 회차 일치여도 거짓.
   */
  @Test
  @DisplayName("다시 볼 뷰 — 사람 수정본 대표이고 공개 회차 기록 일치일 때만 참이다(새 판만으로는 켜지 않는다)")
  void flagsRevisitViews() {
    ReviewFixtures.view(ANIME_ID, 6, EN, "clue-board").adminEdited().insert(guideGen());
    NameRevealFixtures.insertRevealPending(guideGen(), ANIME_ID, 6, EN, "clue-board", "Nami", true);
    ReviewFixtures.view(ANIME_ID, 6, EN, "timeline").adminEdited().insert(guideGen());
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 6, EN, "timeline");
    ReviewFixtures.view(ANIME_ID, 6, EN, "character-graph").adminEdited().insert(guideGen());
    ReviewFixtures.view(ANIME_ID, 6, EN, "character-graph").insert(guideGen());
    guideGen()
        .sql(
            "UPDATE materialized_view_active SET active_version = 1"
                + " WHERE anime_id = :animeId AND boundary_n = 6 AND block_type = 'character-graph'")
        .param("animeId", ANIME_ID)
        .update();
    ReviewFixtures.view(ANIME_ID, 6, EN, "episode-summary").insert(guideGen());
    NameRevealFixtures.insertRevealPending(
        guideGen(), ANIME_ID, 6, EN, "episode-summary", "Nami", true);
    ReviewFixtures.view(ANIME_ID, 6, EN, "world-memo").adminEdited().insert(guideGen());
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 6, EN, "world-memo");
    NameRevealFixtures.insertRevealPending(guideGen(), ANIME_ID, 6, EN, "world-memo", "Nami", true);

    MvcTestResult list = get("/v1/anime/%d/views?boundary=6&lang=en".formatted(ANIME_ID));

    for (String[] expected :
        List.of(
            new String[] {"clue-board", "true"},
            new String[] {"timeline", "false"},
            new String[] {"character-graph", "false"},
            new String[] {"episode-summary", "false"},
            new String[] {"world-memo", "true"})) {
      boolean revisit = Boolean.parseBoolean(expected[1]);
      assertThat(list)
          .bodyJson()
          .extractingPath("$.items[?(@.blockType == '%s')].revisitView".formatted(expected[0]))
          .as(Arrays.toString(expected))
          .isEqualTo(List.of(revisit));
      assertThat(detail(6, EN, expected[0]))
          .bodyJson()
          .extractingPath("$.revisitView")
          .as(Arrays.toString(expected))
          .isEqualTo(revisit);
    }
  }

  /**
   * 사람 확인 대기로 붙든 뷰 — 잡이 사람 수정본 대표 위에 새 판만 쌓고 기록을 붙들었다. 다시 만들어질 뷰가 아니므로 까닭은 없지만 붙든 판이 지금 대표면 다시 볼
   * 뷰다. 대표가 다른 판으로 옮겨 가면 꺼진다. 붙듦에 사실 기록이 겹치면 까닭은 사실 교정이고 다시 볼 뷰다.
   */
  @Test
  @DisplayName("붙든 판이 지금 대표면 다시 볼 뷰이고 까닭은 없다 — 대표가 옮겨 가면 꺼진다")
  void flagsHeldViewsAsRevisitViews() {
    for (String block : List.of("clue-board", "timeline")) {
      ReviewFixtures.view(ANIME_ID, 8, EN, block).adminEdited().insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 8, EN, block).insert(guideGen());
      NameRevealFixtures.insertRevealHold(guideGen(), ANIME_ID, 8, EN, block, "Nami", 1);
    }
    guideGen()
        .sql(
            "UPDATE materialized_view_active SET active_version = 1"
                + " WHERE anime_id = :animeId AND boundary_n = 8 AND block_type = 'clue-board'")
        .param("animeId", ANIME_ID)
        .update();
    ReviewFixtures.view(ANIME_ID, 8, EN, "character-graph").adminEdited().insert(guideGen());
    NameRevealFixtures.insertRevealHold(guideGen(), ANIME_ID, 8, EN, "character-graph", "Nami", 1);
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 8, EN, "character-graph");

    MvcTestResult list = get("/v1/anime/%d/views?boundary=8&lang=en".formatted(ANIME_ID));

    assertOrigin(list, "clue-board", false, null);
    assertOrigin(list, "timeline", false, null);
    assertOrigin(list, "character-graph", true, "fact");
    for (String[] expected :
        List.of(
            new String[] {"clue-board", "true"},
            new String[] {"timeline", "false"},
            new String[] {"character-graph", "true"})) {
      boolean revisit = Boolean.parseBoolean(expected[1]);
      assertThat(list)
          .bodyJson()
          .extractingPath("$.items[?(@.blockType == '%s')].revisitView".formatted(expected[0]))
          .as(Arrays.toString(expected))
          .isEqualTo(List.of(revisit));
      assertThat(detail(8, EN, expected[0]))
          .bodyJson()
          .extractingPath("$.revisitView")
          .as(Arrays.toString(expected))
          .isEqualTo(revisit);
    }
    assertThat(detail(8, EN, "clue-board"))
        .bodyJson()
        .isLenientlyEqualTo(
            """
            {"rebuildPending": false, "rebuildPendingAt": null, "rebuildPendingOrigin": null,
             "revisitView": true}
            """);
  }

  /** 케이스 30 — 다시 만들어질 뷰 수는 두 기록의 합이고 공개 회차 기록은 글자 일치 행만 든다. */
  @Test
  @DisplayName("다시 만들어질 뷰 수에는 공개 회차 일치 행만 든다")
  void rebuildPendingCountsOnlyMatchingRevealRows() {
    for (String block : List.of("timeline", "clue-board", "episode-summary")) {
      ReviewFixtures.view(ANIME_ID, 7, EN, block)
          .status(ReviewFixtures.APPROVED)
          .insert(guideGen());
    }
    FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, 7, EN, "timeline");
    NameRevealFixtures.insertRevealPending(guideGen(), ANIME_ID, 7, EN, "clue-board", "Nami", true);
    NameRevealFixtures.insertRevealPending(
        guideGen(), ANIME_ID, 7, EN, "episode-summary", "Nami", false);

    assertThat(get("/v1/anime/%d/rebuild-pending".formatted(ANIME_ID)))
        .hasStatusOk()
        .bodyJson()
        .isLenientlyEqualTo("{\"total\": 2, \"approved\": 2}");
  }

  private static void assertOrigin(
      MvcTestResult list, String blockType, boolean pending, String origin) {
    assertThat(list)
        .bodyJson()
        .extractingPath("$.items[?(@.blockType == '%s')].rebuildPending".formatted(blockType))
        .as(blockType)
        .isEqualTo(List.of(pending));
    assertThat(list)
        .bodyJson()
        .extractingPath("$.items[?(@.blockType == '%s')].rebuildPendingOrigin".formatted(blockType))
        .asList()
        .as(blockType)
        .containsExactly(origin);
  }

  private MvcTestResult detail(int boundary, String lang, String blockType) {
    return get("/v1/views/%d:%d:%s:%s".formatted(ANIME_ID, boundary, lang, blockType));
  }

  private MvcTestResult get(String uri) {
    return mvc.get()
        .uri(uri)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
