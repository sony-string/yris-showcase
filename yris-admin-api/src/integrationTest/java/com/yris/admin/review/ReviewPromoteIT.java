package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.overview.OverviewFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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
 * 상태 전이 — 승인·일괄 승인·검역 해제·승인 취소를 <strong>실제 계약 함수 위에서</strong> 돌린다.
 *
 * <p>함수를 가짜로 갈아 끼우지 않는다. 사전 판정이 막는 것과 계약이 막는 것이 다르고(명령 잔존·격리·원어 형제는 서버가, 게이트·활성 판·동반 승인은 계약이), 둘의
 * 경계가 이 슬라이스의 약속이다 — 가짜를 세우면 그 경계가 검사되지 않는다.
 *
 * <p>판정자 이름은 세션에서 온다. 해제자 스탬프가 그 이름을 그대로 싣는지 보는 것이, 감사 축이 본문이 아니라 인증 컨텍스트에서 온다는 약속의 확인이다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class ReviewPromoteIT {

  private static final long ANIME_ID = 21L;
  private static final String ACTOR = AdminSessionTestSupport.ACCOUNT_ID;

  private static final List<String> BLOCKS =
      List.of("episode-summary", "clue-board", "timeline", "world-memo", "battle-record");

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    ReviewFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("승인")
  class Approve {

    /** 케이스 16 — 적격 검증 뷰 하나. 원어 형제는 이미 승인이라 동반 전이가 없다. */
    @Test
    @DisplayName("적격 검증 뷰의 승인은 빈 바디 200이고 상태가 승인으로 바뀐다")
    void approvesEligibleView() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("approved").insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "approved", "확인 완료"))
          .hasStatusOk()
          .body()
          .isEmpty();

      assertThat(statusOf("ko", "timeline")).isEqualTo("approved");
    }

    /** 케이스 17 — 일괄 승인은 함수 한 번에 전량이다. 원어 형제가 검증 상태면 계약이 함께 올린다. */
    @Test
    @DisplayName("일괄 승인은 전량 원자이고 원어 형제가 동반 승인된다")
    void approvesBatchAtomically() {
      for (String block : BLOCKS) {
        ReviewFixtures.view(ANIME_ID, 3, "ko", block).status("validated").insert(guideGen());
        ReviewFixtures.view(ANIME_ID, 3, "en", block).status("validated").insert(guideGen());
      }

      assertThat(promote(keys(BLOCKS), "approved", null)).hasStatusOk();

      for (String block : BLOCKS) {
        assertThat(statusOf("ko", block)).isEqualTo("approved");
        assertThat(statusOf("en", block)).as("원어 형제 동반 승인").isEqualTo("approved");
      }
      // 전이 장부는 같은 트랜잭션의 트리거가 쓴다 — 본 전이 5행 + 동반 전이 5행이 세션 이름으로 남는다.
      assertThat(transitions("approved")).as("승인 장부 행 수(본 전이 5 + 동반 5)").isEqualTo(10L);
      assertThat(transitionActors("approved")).containsOnly(ACTOR);
    }

    /** 케이스 18 — 다섯 중 하나에 미소화 명령이 있으면 함수를 부르지 않고 그 키·조건을 싣는다. */
    @Test
    @DisplayName("미소화 명령이 남은 뷰가 섞이면 409이고 아무것도 전이되지 않는다")
    void rejectsBatchWithPendingCommand() {
      for (String block : BLOCKS) {
        ReviewFixtures.view(ANIME_ID, 3, "ko", block).status("validated").insert(guideGen());
        ReviewFixtures.view(ANIME_ID, 3, "en", block).status("approved").insert(guideGen());
      }
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "delta_correct",
          ReviewFixtures.targetKey(ANIME_ID, 3, "ko", "timeline"),
          OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC));

      MvcTestResult result = promote(keys(BLOCKS), "approved", null);

      assertThat(result)
          .hasStatus(409)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "transition-conflict", "status": 409,
               "conflicts": [{"viewKey": "21:3:ko:timeline", "condition": "pending-commands"}]}
              """);
      assertThat(result).bodyJson().extractingPath("$.detail").isNotNull();
      for (String block : BLOCKS) {
        assertThat(statusOf("ko", block)).isEqualTo("validated");
      }
      assertThat(transitions("approved")).as("거절된 일괄은 장부에 아무 행도 남기지 않는다").isZero();
    }

    /** 케이스 19 — 초안이 섞인 요청은 상태 조건으로 걸린다. */
    @Test
    @DisplayName("검증 상태가 아닌 뷰가 섞이면 409 status다")
    void rejectsDraftInBatch() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board").status("draft").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("approved").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "clue-board").status("approved").insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline", "21:3:ko:clue-board"), "approved", null))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts")
          .isEqualTo(List.of(Map.of("viewKey", "21:3:ko:clue-board", "condition", "status")));
      assertThat(statusOf("ko", "timeline")).isEqualTo("validated");
    }

    /** 케이스 53 — 확인 체크 신호는 단건 승인을 막지 않는다. 화면이 체크를 요구하고 서버는 통과시킨다. */
    @Test
    @DisplayName("확인 체크 신호만 켜진 검증 뷰는 승인된다")
    void approvesViewWithAcknowledgeableSignal() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline")
          .status("validated")
          .harnessSignal()
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("published").insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "approved", null)).hasStatusOk();
      assertThat(statusOf("ko", "timeline")).isEqualTo("approved");
    }

    /** 케이스 55 — 사람 해소가 필수인 두 신호는 승인을 막는다. */
    @Test
    @DisplayName("격리·검역 신호가 있으면 409이고 그 조건이 실린다")
    void rejectsHumanRequiredSignals() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline")
          .status("validated")
          .isolated("oversize_400kb")
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board")
          .status("validated")
          .quarantined()
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("approved").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "clue-board").status("approved").insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "approved", null))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts[0].condition")
          .isEqualTo("isolation");
      assertThat(promote(List.of("21:3:ko:clue-board"), "approved", null))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts[0].condition")
          .isEqualTo("quarantine");
      assertThat(statusOf("ko", "timeline")).isEqualTo("validated");
      assertThat(statusOf("ko", "clue-board")).isEqualTo("validated");
    }

    /** 케이스 56 — 원어 형제가 초안이면 계약이 전량을 되돌린다. 그 거절을 앞에서 가른다. */
    @Test
    @DisplayName("원어 형제가 승인 가능 계열이 아니면 409 source-not-approvable이다")
    void rejectsTranslationWhenSourceIsDraft() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("draft").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board").status("validated").insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "approved", null))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts[0].condition")
          .isEqualTo("source-not-approvable");
      assertThat(promote(List.of("21:3:ko:clue-board"), "approved", null))
          .as("원어 형제 부재도 같은 거절이다")
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts[0].condition")
          .isEqualTo("source-not-approvable");
      assertThat(statusOf("ko", "timeline")).isEqualTo("validated");
      assertThat(statusOf("en", "timeline")).isEqualTo("draft");
    }

    /** 원어 행의 승인에는 형제 축이 없다. */
    @Test
    @DisplayName("원어 뷰는 형제 없이 승인된다")
    void approvesSourceViewWithoutSibling() {
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("validated").insert(guideGen());

      assertThat(promote(List.of("21:3:en:timeline"), "approved", null)).hasStatusOk();
      assertThat(statusOf("en", "timeline")).isEqualTo("approved");
    }

    @Test
    @DisplayName("없는 뷰가 섞이면 404 not-found다")
    void rejectsMissingView() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline", "21:3:ko:clue-board"), "approved", null))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }
  }

  @Nested
  @DisplayName("검역 해제")
  class Release {

    /** 케이스 20 — 검역 초안의 해제는 상태를 올리고 해제자·시각을 남기며 신호를 내린다. */
    @Test
    @DisplayName("검역 초안을 해제하면 검증 상태가 되고 해제자가 세션 이름으로 찍힌다")
    void releasesQuarantinedDraft() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").quarantined().insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "validated", "원작 대조 완료")).hasStatusOk();

      Map<String, Object> row = activeRow("ko", "timeline");
      assertThat(row.get("status")).isEqualTo("validated");
      assertThat(row.get("signal_forward_bleed")).isEqualTo(false);
      assertThat(row.get("released_by")).isEqualTo(ACTOR);
      assertThat(row.get("released_at")).isNotNull();
    }

    /** 케이스 21·57 — 검역이 없거나 초안이 아니면 사전 판정이 막는다. */
    @Test
    @DisplayName("검역 없는 초안·검증 상태의 검역 뷰는 409다")
    void rejectsIneligibleRelease() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board")
          .status("validated")
          .quarantined()
          .insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "validated", null))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts[0].condition")
          .isEqualTo("quarantine");
      assertThat(promote(List.of("21:3:ko:clue-board"), "validated", null))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts[0].condition")
          .isEqualTo("status");
    }

    /** 케이스 58 — 게이트 재확인은 계약 몫이고 서버는 그 열을 볼 수 없어 사유를 가리지 못한다. */
    @Test
    @DisplayName("게이트 미통과 뷰의 해제는 계약이 0행으로 끝내고 409 gate-unknown이다")
    void mapsGateFailureToGateUnknown() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline")
          .quarantined()
          .gates(false, true)
          .insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "validated", null))
          .hasStatus(409)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"type": "transition-conflict",
               "conflicts": [{"viewKey": "21:3:ko:timeline", "condition": "gate-unknown"}]}
              """);
      assertThat(statusOf("ko", "timeline")).isEqualTo("draft");
    }

    /** 케이스 59 — 검역의 원인은 delta라 같은 delta에 걸린 다른 초안 검역 뷰도 계약이 함께 푼다. */
    @Test
    @DisplayName("같은 delta에 걸린 다른 검역 뷰도 함께 해제된다")
    void releasesCompanionViewsSharingDelta() {
      String detail =
          "{\"deltas\": [{\"delta_id\": \"d-1\", \"episode_ordinal\": 1, \"evidence\": [],"
              + " \"evidence_valid\": false}]}";
      for (String block : List.of("world-memo", "timeline", "clue-board")) {
        ReviewFixtures.view(ANIME_ID, 3, "ko", block).quarantined().insert(guideGen());
        ReviewFixtures.insertReason(
            guideGen(), ANIME_ID, 3, "ko", block, "forward_bleed", "evidence_missing", detail);
      }

      assertThat(promote(List.of("21:3:ko:world-memo"), "validated", null)).hasStatusOk();

      for (String block : List.of("world-memo", "timeline", "clue-board")) {
        Map<String, Object> row = activeRow("ko", block);
        assertThat(row.get("status")).as(block).isEqualTo("validated");
        assertThat(row.get("released_by")).as(block).isEqualTo(ACTOR);
      }
      assertThat(transitions("validated")).as("해제 장부 행 수(요청 1 + 동반 2)").isEqualTo(3L);
    }

    /** 케이스 62 — 계약이 해제를 원자로 묶지 않아 다건을 받지 않는다. */
    @Test
    @DisplayName("해제·취소에 키가 둘이면 400 invalid-request다")
    void rejectsMultipleKeysForSingleTransitions() {
      assertThat(promote(List.of("21:3:ko:timeline", "21:3:ko:clue-board"), "validated", null))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(promote(List.of("21:3:ko:timeline", "21:3:ko:clue-board"), "draft", null))
          .hasStatus(400);
    }
  }

  @Nested
  @DisplayName("승인 취소")
  class Demote {

    /** 케이스 22 — 게시 전 승인은 초안으로 되돌린다. */
    @Test
    @DisplayName("게시 전 승인 뷰의 취소는 초안으로 돌아간다")
    void demotesApprovedView() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("approved").insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "draft", "재검토")).hasStatusOk();
      assertThat(statusOf("ko", "timeline")).isEqualTo("draft");
    }

    /** 케이스 23 — 게시본이 나간 뷰는 초안으로 갈 통로가 없다. 화면은 내림 안내를 이 조건으로 만든다. */
    @Test
    @DisplayName("게시 중인 뷰의 취소는 409 published다")
    void rejectsDemoteOfPublishedView() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("published").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board").status("validated").insert(guideGen());

      assertThat(promote(List.of("21:3:ko:timeline"), "draft", null))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts[0].condition")
          .isEqualTo("published");
      assertThat(promote(List.of("21:3:ko:clue-board"), "draft", null))
          .hasStatus(409)
          .bodyJson()
          .extractingPath("$.conflicts[0].condition")
          .isEqualTo("status");
      assertThat(statusOf("ko", "timeline")).isEqualTo("published");
    }
  }

  @Nested
  @DisplayName("요청 형식")
  class RequestShape {

    /** 케이스 25·26 — 목표 상태와 목록의 형식 위반은 요청 위반이다. */
    @Test
    @DisplayName("이 표면 밖 목표 상태와 빈 목록은 400 invalid-request다")
    void rejectsShapeViolations() {
      assertThat(promote(List.of("21:3:ko:timeline"), "published", null))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(promote(List.of(), "approved", null))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-request");
      assertThat(promote(List.of("21:ko"), "approved", null))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }

    /** 케이스 41 — 409도 RFC 9457 구조 그대로다. */
    @Test
    @DisplayName("409는 type·title·status·detail을 갖춘 ProblemDetail이다")
    void problemDetailShape() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());

      MvcTestResult result = promote(List.of("21:3:ko:timeline"), "approved", null);

      assertThat(result).hasStatus(409);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("transition-conflict");
      assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Conflict");
      assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(409);
      assertThat(result).bodyJson().extractingPath("$.detail").isNotNull();
    }
  }

  private static List<String> keys(List<String> blocks) {
    return blocks.stream().map(block -> "21:3:ko:" + block).toList();
  }

  private MvcTestResult promote(List<String> viewKeys, String targetStatus, String reason) {
    String keysJson =
        viewKeys.stream().map(key -> "\"" + key + "\"").reduce((a, b) -> a + ", " + b).orElse("");
    String body =
        "{\"viewKeys\": [%s], \"targetStatus\": \"%s\"%s}"
            .formatted(
                keysJson, targetStatus, reason == null ? "" : ", \"reason\": \"" + reason + "\"");
    return mvc.post()
        .uri("/v1/views/promote")
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .session(session())
        .exchange();
  }

  private String statusOf(String lang, String blockType) {
    return (String) activeRow(lang, blockType).get("status");
  }

  /** 활성 판 한 줄 — 상태·검역 신호·해제 스탬프. */
  private Map<String, Object> activeRow(String lang, String blockType) {
    return guideGen()
        .sql(
            """
            SELECT mv.status, mv.signal_forward_bleed, mv.released_by, mv.released_at
              FROM materialized_view mv
              JOIN materialized_view_active ap
                ON ap.anime_id = mv.anime_id AND ap.boundary_n = mv.boundary_n
               AND ap.lang = mv.lang AND ap.block_type = mv.block_type
               AND ap.active_version = mv.version
             WHERE mv.anime_id = :animeId AND mv.boundary_n = 3
               AND mv.lang = :lang AND mv.block_type = :blockType
            """)
        .param("animeId", ANIME_ID)
        .param("lang", lang)
        .param("blockType", blockType)
        .query()
        .singleRow();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(ACTOR, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }

  /**
   * 전이 장부에서 이 세션이 일으킨 그 목표 상태의 행 수 — 픽스처 INSERT도 장부에 적히므로(AFTER INSERT 트리거) 행위자로 걸러 어드민 조작분만 센다.
   * 거절은 0, 동반 전이는 요청 밖 행까지 센다.
   */
  private long transitions(String toStatus) {
    return guideGen()
        .sql(
            "SELECT count(*) FROM view_status_transition"
                + " WHERE to_status = :toStatus AND actor = :actor")
        .param("toStatus", toStatus)
        .param("actor", ACTOR)
        .query(Long.class)
        .single();
  }

  private List<String> transitionActors(String toStatus) {
    return guideGen()
        .sql("SELECT actor FROM view_status_transition WHERE to_status = :toStatus")
        .param("toStatus", toStatus)
        .query(String.class)
        .list();
  }
}
