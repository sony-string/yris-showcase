package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.publish.PublishFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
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
 * 검역 유지 확인과 대표 판 지정 — <strong>실제 계약 함수 위에서</strong>.
 *
 * <p>대표 판 지정의 억제 갈래는 계약 뷰에 원천 열이 없어 계약의 거절 문면이 유일한 판정 재료다. 가짜를 세우면 그 문면 대조가 검사되지 않는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class ReviewHoldAndSelectIT {

  private static final long ANIME_ID = 21L;
  private static final String ACTOR = AdminSessionTestSupport.ACCOUNT_ID;
  private static final String OTHER_ACTOR = "admin-example2";
  private static final String VIEW_KEY = "21:3:ko:timeline";

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    ReviewFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("검역 유지 확인")
  class Hold {

    /** 케이스 27 — 상태는 그대로, 확인자·시각만 찍힌다. 본문은 없다. */
    @Test
    @DisplayName("검역 뷰의 유지 확인은 빈 바디 200이고 확인자가 세션 이름으로 찍힌다")
    void stampsConfirmation() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").quarantined().insert(guideGen());

      assertThat(hold(VIEW_KEY, null, ACTOR)).hasStatusOk().body().isEmpty();

      Map<String, Object> row = activeRow();
      assertThat(row.get("status")).as("상태는 바뀌지 않는다").isEqualTo("draft");
      assertThat(row.get("signal_forward_bleed")).isEqualTo(true);
      assertThat(row.get("quarantine_confirmed_by")).isEqualTo(ACTOR);
      assertThat(row.get("quarantine_confirmed_at")).isNotNull();
    }

    /** 케이스 28 — 검역이 없으면 확인할 것이 없다. */
    @Test
    @DisplayName("검역 없는 뷰는 409 no-quarantine이고 없는 뷰는 404다")
    void rejectsWithoutQuarantine() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());

      assertThat(hold(VIEW_KEY, "{}", ACTOR))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("no-quarantine");
      assertThat(activeRow().get("quarantine_confirmed_by")).isNull();
      assertThat(hold("21:3:ko:clue-board", "{}", ACTOR))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }

    /** 케이스 29 — 재확인도 200이고 스탬프는 마지막 확인으로 갱신된다(계약이 덮어쓴다). */
    @Test
    @DisplayName("재확인은 200이고 확인자·시각이 마지막 값으로 갱신된다")
    void overwritesOnReconfirmation() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").quarantined().insert(guideGen());

      assertThat(hold(VIEW_KEY, "{}", ACTOR)).hasStatusOk();
      Instant first = ((Timestamp) activeRow().get("quarantine_confirmed_at")).toInstant();
      assertThat(hold(VIEW_KEY, "{\"reason\": \"ignored\"}", OTHER_ACTOR)).hasStatusOk();

      Map<String, Object> row = activeRow();
      assertThat(row.get("quarantine_confirmed_by")).isEqualTo(OTHER_ACTOR);
      assertThat(((Timestamp) row.get("quarantine_confirmed_at")).toInstant())
          .as("계약이 시각을 무조건 덮는다 — 두 번째 호출은 다른 트랜잭션이라 시각이 앞선다")
          .isAfter(first);
    }
  }

  @Nested
  @DisplayName("대표 판 지정")
  class Select {

    /** 케이스 30 — 게시 전이면 앞·뒤 어느 판으로도 옮길 수 있다. 상태는 바뀌지 않는다. */
    @Test
    @DisplayName("게시 전 뷰의 다른 판을 지정하면 포인터만 옮겨진다")
    void movesActivePointer() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("approved").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());
      assertThat(activeVersion()).isEqualTo(2);

      assertThat(select(VIEW_KEY, "{\"version\": 1}")).hasStatusOk().body().isEmpty();

      assertThat(activeVersion()).isEqualTo(1);
      assertThat(activeRow().get("status")).as("고른 판의 상태가 그대로 활성이 된다").isEqualTo("approved");
    }

    /** 케이스 31 — 게시 중인 뷰에서 포인터를 떼면 사용자에게 열려 있던 회차가 닫힌다. */
    @Test
    @DisplayName("게시 중인 뷰는 409 version-select-conflict published다")
    void rejectsPublishedView() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("approved").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("published").insert(guideGen());

      assertThat(select(VIEW_KEY, "{\"version\": 1}"))
          .hasStatus(409)
          .bodyJson()
          .isLenientlyEqualTo("{\"type\": \"version-select-conflict\", \"reason\": \"published\"}");
      assertThat(activeVersion()).isEqualTo(2);
    }

    /** 케이스 32 — 바뀌는 것이 없는 호출을 성공으로 위장하지 않는다. */
    @Test
    @DisplayName("이미 대표인 판은 409 already-active다")
    void rejectsAlreadyActiveVersion() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());

      assertThat(select(VIEW_KEY, "{\"version\": 2}"))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.reason")
          .isEqualTo("already-active");
    }

    /** 케이스 33·61 — 억제 중은 계약 뷰에 열이 없어 계약의 거절 문면으로 가른다. */
    @Test
    @DisplayName("억제 중인 뷰는 계약 거절이 409 suppressed로 접힌다")
    void mapsSuppressionFromContractRejection() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("hidden").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());
      PublishFixtures.suppress(guideGen(), ANIME_ID, 3, "ko", "timeline");

      assertThat(select(VIEW_KEY, "{\"version\": 1}"))
          .hasStatus(409)
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"type\": \"version-select-conflict\", \"reason\": \"suppressed\"}");
      assertThat(activeVersion()).isEqualTo(2);
    }

    /** 억제의 정본은 장부다 — 상태와 무관하게 활성 억제 행 하나가 판 선택을 막는다. */
    @Test
    @DisplayName("상태가 검증이어도 억제 장부에 활성 행이 있으면 409 suppressed다")
    void suppressionLedgerAloneBlocksSelection() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      PublishFixtures.suppress(guideGen(), ANIME_ID, 3, "ko", "timeline");

      assertThat(select(VIEW_KEY, "{\"version\": 1}"))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.reason")
          .isEqualTo("suppressed");
      assertThat(activeVersion()).isEqualTo(2);
    }

    /** 부재 두 갈래(뷰·판)는 계약이 서로 다른 문면으로 갈라 준다. */
    @Test
    @DisplayName("없는 판·없는 뷰는 404 not-found다")
    void mapsMissingFromContractRejection() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());

      assertThat(select(VIEW_KEY, "{\"version\": 99}"))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
      assertThat(select("21:3:ko:clue-board", "{\"version\": 1}")).hasStatus(404);
    }

    /** 케이스 10 — 어휘 밖 블록 종류는 조작에서는 계약 거절이 요청 위반으로 접힌다. */
    @Test
    @DisplayName("어휘 밖 블록 종류·판 번호 형식 위반은 400 invalid-request다")
    void rejectsVocabularyAndShapeViolations() {
      assertThat(select("21:3:ko:foo-bar", "{\"version\": 1}"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(select(VIEW_KEY, "{\"version\": 0}")).hasStatus(400);
      assertThat(select(VIEW_KEY, "{}")).hasStatus(400);
      assertThat(select("21:ko", "{\"version\": 1}"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }
  }

  private MvcTestResult hold(String viewKey, String body, String actor) {
    var request =
        mvc.post().uri("/v1/views/" + viewKey + "/hold-quarantine").session(session(actor));
    if (body != null) {
      request = request.contentType(MediaType.APPLICATION_JSON).content(body);
    }
    return request.exchange();
  }

  private MvcTestResult select(String viewKey, String body) {
    return mvc.post()
        .uri("/v1/views/" + viewKey + "/active-version")
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .session(session(ACTOR))
        .exchange();
  }

  private int activeVersion() {
    return guideGen()
        .sql(
            """
            SELECT active_version FROM materialized_view_active
             WHERE anime_id = :animeId AND boundary_n = 3 AND lang = 'ko' AND block_type = 'timeline'
            """)
        .param("animeId", ANIME_ID)
        .query(Integer.class)
        .single();
  }

  private Map<String, Object> activeRow() {
    return guideGen()
        .sql(
            """
            SELECT mv.status, mv.signal_forward_bleed, mv.quarantine_confirmed_by,
                   mv.quarantine_confirmed_at
              FROM materialized_view mv
              JOIN materialized_view_active ap
                ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
               AND ap.lang = mv.lang AND ap.block_type = mv.block_type
               AND ap.active_version = mv.version
             WHERE mv.anime_id = :animeId AND mv.boundary_n = 3
               AND mv.lang = 'ko' AND mv.block_type = 'timeline'
            """)
        .param("animeId", ANIME_ID)
        .query()
        .singleRow();
  }

  private static MockHttpSession session(String actor) {
    return AdminSessionTestSupport.authenticatedSession(actor, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
