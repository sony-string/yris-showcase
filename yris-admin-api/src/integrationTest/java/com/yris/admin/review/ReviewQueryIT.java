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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 조회 4종을 <strong>실제 계약 뷰 위에서</strong> 돌린다 — 목록·상세·판 이력·판 본문.
 *
 * <p>뷰를 가짜로 갈아 끼우지 않는다. 이 슬라이스의 약속 절반이 «계약 열이 응답 필드로 어떻게 옮겨지는가»이고, 그 열은 raw 표 위에 선 뷰가 만든다 — 가짜를 세우면
 * 검사되는 것은 번역기의 분기뿐이고 계약과의 정합은 하나도 확인되지 않는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(
    properties = {
      "admin.observability.langfuse-base-url=https://langfuse.example",
      "yris.asset.base-url=https://asset.test"
    })
class ReviewQueryIT {

  private static final long ANIME_ID = 21L;
  private static final String ACTOR = AdminSessionTestSupport.ACCOUNT_ID;

  @Autowired private MockMvcTester mvc;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    ReviewFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("목록")
  class Queue {

    /** 케이스 1 — 행은 블록 종류의 계약 순서로 온다. 넣은 순서가 아니다. */
    @Test
    @DisplayName("경계·언어의 행을 블록 계약 순서로 내고 최대 경계를 싣는다")
    void listsRowsInContractOrder() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "episode-summary").harnessSignal().insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "ability-table").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").insert(guideGen());

      MvcTestResult result = get("/v1/anime/21/views?boundary=3&lang=ko");

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[*].blockType")
          .isEqualTo(List.of("episode-summary", "clue-board", "timeline", "ability-table"));
      assertThat(result).bodyJson().extractingPath("$.maxBoundary").isEqualTo(3);
      assertThat(result).bodyJson().extractingPath("$.items[0].signalCount").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.items[0].status").isEqualTo("draft");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[2].viewKey")
          .isEqualTo("21:3:ko:timeline");
    }

    /** 케이스 2 — 경계를 생략하면 그 언어의 최대 경계에 착지한다. 언어를 바꾸면 그 언어 기준으로 다시 온다. */
    @Test
    @DisplayName("경계 생략은 요청 언어의 최대 경계다")
    void landsOnMaxBoundaryOfRequestedLang() {
      ReviewFixtures.view(ANIME_ID, 5, "ko", "timeline").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 12, "ko", "timeline").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 13, "en", "timeline").insert(guideGen());

      MvcTestResult ko = get("/v1/anime/21/views?lang=ko");
      assertThat(ko).bodyJson().extractingPath("$.maxBoundary").isEqualTo(12);
      assertThat(ko).bodyJson().extractingPath("$.items[0].viewKey").isEqualTo("21:12:ko:timeline");
      assertThat(ko).bodyJson().extractingPath("$.items.length()").isEqualTo(1);

      assertThat(get("/v1/anime/21/views?lang=en"))
          .bodyJson()
          .extractingPath("$.maxBoundary")
          .isEqualTo(13);
    }

    /** 케이스 3 — 뷰가 없는 작품은 오류가 아니라 «아직 만들어진 것이 없다»다. */
    @Test
    @DisplayName("뷰가 하나도 없으면 최대 경계 null·빈 행·200이다")
    void emptyAnimeIsNotAnError() {
      assertThat(get("/v1/anime/21/views?lang=ko"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"maxBoundary\": null, \"items\": []}");
    }

    /** 케이스 4 — 언어 생략은 조회 파라미터 위반이다. 프레임워크에 맡기면 요청 위반으로 덮인다. */
    @Test
    @DisplayName("언어 생략·경계 형식·필터 어휘 위반은 400 invalid-query다")
    void rejectsMalformedQuery() {
      assertThat(get("/v1/anime/21/views"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
      assertThat(get("/v1/anime/21/views?lang=ko&boundary=abc")).hasStatus(400);
      assertThat(get("/v1/anime/21/views?lang=ko&unreviewedOnly=maybe")).hasStatus(400);
    }

    /** 케이스 5 — 미검수 필터는 사람 승인 판정을 아직 거치지 않은 두 상태만 남긴다. */
    @Test
    @DisplayName("미검수만 필터는 초안·검증 행만 남기고 생략은 전 상태다")
    void unreviewedOnlyFilter() {
      ReviewFixtures.view(ANIME_ID, 2, "ko", "timeline").status("draft").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 2, "ko", "clue-board").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 2, "ko", "world-memo").status("approved").insert(guideGen());

      assertThat(get("/v1/anime/21/views?lang=ko&boundary=2&unreviewedOnly=true"))
          .bodyJson()
          .extractingPath("$.items[*].status")
          .isEqualTo(List.of("validated", "draft"));
      assertThat(get("/v1/anime/21/views?lang=ko&boundary=2"))
          .bodyJson()
          .extractingPath("$.items[*].blockType")
          .isEqualTo(List.of("clue-board", "timeline", "world-memo"));
    }

    /** 케이스 6 — 최대 경계는 필터와 무관하다. 최대 경계가 승인 뷰뿐이어도 그 값 그대로다. */
    @Test
    @DisplayName("최대 경계는 미검수 필터와 무관하게 계산된다")
    void maxBoundaryIgnoresFilters() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 7, "ko", "timeline").status("approved").insert(guideGen());

      MvcTestResult result = get("/v1/anime/21/views?lang=ko&unreviewedOnly=true");

      assertThat(result).bodyJson().extractingPath("$.maxBoundary").isEqualTo(7);
      assertThat(result).bodyJson().extractingPath("$.items.length()").isEqualTo(0);
    }

    /** 케이스 7 — 일괄 자격은 서버 판정값이다. 검증·무신호·무명령·원어 적격이면 참, 명령 하나면 거짓. */
    @Test
    @DisplayName("일괄 자격은 검증·무신호·무명령·원어 적격에서 참이고 명령이 있으면 거짓이다")
    void batchApprovableFollowsPolicy() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "clue-board").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "world-memo").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "world-memo").status("draft").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "battle-record")
          .status("validated")
          .harnessSignal()
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "battle-record").status("approved").insert(guideGen());
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "block_regen",
          ReviewFixtures.targetKey(ANIME_ID, 3, "ko", "clue-board"),
          OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC));

      MvcTestResult result = get("/v1/anime/21/views?lang=ko&boundary=3");

      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[?(@.blockType == 'timeline')].isBatchApprovable")
          .isEqualTo(List.of(true));
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[?(@.blockType == 'clue-board')].isBatchApprovable")
          .as("미소화 명령 1건이 자격을 막는다")
          .isEqualTo(List.of(false));
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[?(@.blockType == 'world-memo')].isBatchApprovable")
          .as("원어 형제가 초안이면 번역 행은 묶을 수 없다")
          .isEqualTo(List.of(false));
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[?(@.blockType == 'battle-record')].isBatchApprovable")
          .as("확인 체크 신호가 켜진 행은 일괄에서 빠진다")
          .isEqualTo(List.of(false));
    }
  }

  @Nested
  @DisplayName("상세")
  class Detail {

    /** 케이스 8 — 카드 지목은 상세에 동봉되고, 출처는 언어·판 번호·좌표가 전부 맞는 곁표 행에서만 붙으며 번역 뷰에서도 근원 방식이 열린다. */
    @Test
    @DisplayName("카드 지목을 동봉하고 판·좌표가 맞는 출처만 붙으며 번역 뷰에서도 근원 방식이 열린다")
    void embedsCardTargets() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "character-graph")
          .status("validated")
          .cardTargets(
              """
              [{"view_path": "characters.0", "fold_key": "k0", "fact_path": "", "editable_fields": ["description"]},
               {"view_path": "characters.1", "fold_key": "k1", "fact_path": "", "editable_fields": []},
               {"view_path": "characters.2", "fold_key": "k2", "fact_path": "relations.0",
                "episode_ordinal": 2, "editable_fields": ["relationLine", "description"]}]
              """)
          .insert(guideGen());
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          3,
          "ko",
          "character-graph",
          "characters.2",
          "k2",
          "relations.0",
          2,
          """
          [{"fold_key": "k2", "episode_ordinal": 2, "fact_path": "relations.0",
            "fields": {"description": "An old rival."}}]
          """);
      // 사실 경로가 다른 옛 좌표의 출처 — 붙지 않는다.
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          3,
          "ko",
          "character-graph",
          "characters.0",
          "k0",
          "elsewhere.0",
          1,
          """
          [{"fold_key": "k0", "episode_ordinal": 1, "fact_path": "elsewhere.0",
            "fields": {"description": "x"}}]
          """);

      // 판 번호가 활성 판과 다른 출처(판이 바뀐 뒤 아직 다시 채워지지 않음) — 붙지 않는다.
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          3,
          "ko",
          "character-graph",
          999,
          "characters.1",
          "k1",
          "",
          1,
          """
          [{"fold_key": "k1", "episode_ordinal": 1, "fact_path": "", "fields": {"description": "x"}}]
          """);

      MvcTestResult result = get("/v1/views/21:3:ko:character-graph");

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.cardTargets.length()").isEqualTo(3);
      Map<String, Object> expected = new java.util.HashMap<>();
      expected.put("viewPath", "characters.2");
      expected.put("editableFields", List.of("relationLine", "description"));
      expected.put("foldKey", "k2");
      expected.put("factPath", "relations.0");
      expected.put("episodeOrdinal", 2);
      expected.put("factCardCount", 1);
      expected.put("sourceEditable", true);
      expected.put("removable", true);
      expected.put(
          "sources",
          List.of(
              Map.of(
                  "foldKey",
                  "k2",
                  "episodeOrdinal",
                  2,
                  "factPath",
                  "relations.0",
                  "fields",
                  Map.of("description", "An old rival."))));
      assertThat(result).bodyJson().extractingPath("$.cardTargets[2]").isEqualTo(expected);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.cardTargets[0].sources")
          .as("좌표가 하나라도 다르면 출처가 붙지 않는다")
          .isNull();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.cardTargets[1].sources")
          .as("판 번호가 활성 판과 다르면 출처가 붙지 않는다")
          .isNull();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.cardTargets[0].sourceEditable")
          .as("출처가 없으면 원천 사실 고치기는 닫힌다")
          .isEqualTo(false);
    }

    /** 케이스 8-1 — 원어 뷰는 근원 방식이 열리고, 같은 사실이 낸 카드 수와 재개전 카드의 삭제 불가가 실린다. */
    @Test
    @DisplayName("원어 뷰는 근원 방식 가능 여부와 같은 사실의 카드 수를 싣는다")
    void embedsSourceCapabilityOnSourceLanguage() {
      ReviewFixtures.view(ANIME_ID, 3, "en", "deduction-board")
          .status("validated")
          .cardTargets(
              """
              [{"view_path": "suspects.0", "fold_key": "s1", "fact_path": "suspects.0",
                "episode_ordinal": 1, "editable_fields": ["claim"]},
               {"view_path": "suspects.1", "fold_key": "s1", "fact_path": "suspects.1",
                "episode_ordinal": 1, "editable_fields": []},
               {"view_path": "suspects.2", "fold_key": "b1#2", "fact_path": "",
                "episode_ordinal": 3, "editable_fields": ["claim"]}]
              """)
          .insert(guideGen());
      for (String[] card :
          new String[][] {
            {"suspects.0", "s1", "suspects.0", "1"},
            {"suspects.1", "s1", "suspects.1", "1"},
            {"suspects.2", "b1#2", "", "3"}
          }) {
        ReviewFixtures.insertCardSource(
            guideGen(),
            ANIME_ID,
            3,
            "en",
            "deduction-board",
            card[0],
            card[1],
            card[2],
            Integer.parseInt(card[3]),
            """
            [{"fold_key": "%s", "episode_ordinal": %s, "fact_path": "%s", "fields": {"claim": "c"}}]
            """
                .formatted(card[1], card[3], card[2]));
      }

      MvcTestResult result = get("/v1/views/21:3:en:deduction-board");

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.cardTargets[*].factCardCount")
          .isEqualTo(List.of(2, 2, 1));
      assertThat(result)
          .bodyJson()
          .extractingPath("$.cardTargets[*].sourceEditable")
          .as("고칠 필드가 없는 카드는 값 교정을 받을 수 없다")
          .isEqualTo(List.of(true, false, true));
      assertThat(result)
          .bodyJson()
          .extractingPath("$.cardTargets[*].removable")
          .as("재개전 카드는 삭제할 수 없다")
          .isEqualTo(List.of(true, true, false));
    }

    /** 케이스 9 — 관측 주소는 서버가 완성한다. 식별자가 없으면 주소도 없다. */
    @Test
    @DisplayName("관측 주소는 식별자가 있으면 완성 주소, 없으면 null이다")
    void assemblesTraceUrl() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").traceId("run-1").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board").insert(guideGen());

      assertThat(get("/v1/views/21:3:ko:timeline"))
          .bodyJson()
          .extractingPath("$.generatedTraceUrl")
          .isEqualTo("https://langfuse.example/trace/run-1");
      assertThat(get("/v1/views/21:3:ko:clue-board"))
          .bodyJson()
          .extractingPath("$.generatedTraceUrl")
          .isNull();
    }

    /** 케이스 10·12 — 어휘 밖 블록 종류는 형식 위반이 아니라 부재다(원천 표의 제약으로 그런 행은 없다). */
    @Test
    @DisplayName("없는 뷰와 어휘 밖 블록 종류는 404 not-found다")
    void missingViewIsNotFound() {
      assertThat(get("/v1/views/21:3:ko:foo-bar"))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
      assertThat(get("/v1/views/21:3:ko:timeline")).hasStatus(404);
    }

    /** 케이스 11 — 콜론 4튜플 위반은 조회 파라미터 위반이다. */
    @Test
    @DisplayName("뷰 키 형식 위반은 400 invalid-query다")
    void malformedViewKey() {
      assertThat(get("/v1/views/21:1:ko"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
      assertThat(get("/v1/views/21:abc:ko:timeline")).hasStatus(400);
    }

    /** 케이스 43·47·51 — 스칼라 축은 그대로 오고 게이트 2값은 응답에 없다. */
    @Test
    @DisplayName("사람 수정본 여부·해제 이력·마스킹 실측은 그대로 오고 게이트 키는 없다")
    void carriesScalarsWithoutGateKeys() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline")
          .status("validated")
          .adminEdited()
          .released("admin-example2")
          .confirmed("admin-example3")
          .masking(2, List.of("Roronoa Zoro", "Nami"))
          .payload("{\"view\": {\"timeline\": [{\"title\": \"t\"}]}}")
          .insert(guideGen());

      MvcTestResult result = get("/v1/views/21:3:ko:timeline");

      assertThat(result)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"status": "validated", "adminEdited": true, "releasedBy": "admin-example2",
               "quarantineConfirmedBy": "admin-example3", "maskTokenCount": 2,
               "maskedSurfaces": ["Roronoa Zoro", "Nami"], "pendingCommandCount": 0,
               "payload": {"view": {"timeline": [{"title": "t"}]}}, "sourceStatus": null,
               "sourceQuality": null, "hallucination": null, "reasons": {}}
              """);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.reasons")
          .as("사유 축은 기록이 없으면 키 자체가 없다 — null 키가 실리면 안 된다")
          .isEqualTo(java.util.Map.of());
      assertThat(result).bodyJson().extractingPath("$.releasedAt").isNotNull();
      assertThat(result).bodyJson().extractingPath("$.quarantineConfirmedAt").isNotNull();
      assertThat(result).bodyJson().extractingPath("$.payloadLen").isNotNull();
      assertThat(result).bodyText().doesNotContain("gate1Passed").doesNotContain("gate2Passed");
    }

    /** 케이스 45·52 — 자문은 발췌를 평탄화하고, 하네스 사유는 지적 목록을 싣지 않는다. */
    @Test
    @DisplayName("자문 축은 발췌를 이어 싣고 하네스 사유에는 지적 목록이 없다")
    void advisoryAndHarnessReasons() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").harnessSignal().insert(guideGen());
      ReviewFixtures.insertReason(
          guideGen(),
          ANIME_ID,
          3,
          "ko",
          "timeline",
          "advisory_score",
          "hallucination",
          "{\"hallucination_delta_ids\": [\"a\", \"b\"], \"hallucination_count\": 2,"
              + " \"deltas\": [{\"delta_id\": \"a\", \"claims\": [\"x\"]},"
              + " {\"delta_id\": \"b\", \"claims\": [\"y\", \"z\"]}]}");
      ReviewFixtures.insertReason(
          guideGen(),
          ANIME_ID,
          3,
          "ko",
          "timeline",
          "harness",
          "no_progress",
          "{\"rounds_attempted\": 1, \"repair_adopted\": false, \"view_stop_reason\": \"no_progress\","
              + " \"findings\": [{\"criterion\": \"c\", \"target\": \"HARNESS-FINDING-TARGET\"}]}");
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board").insert(guideGen());

      MvcTestResult result = get("/v1/views/21:3:ko:timeline");

      assertThat(result)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"hallucination": {"reasonCode": "hallucination", "count": 2, "claims": ["x", "y", "z"]},
               "reasons": {"harness": {"code": "no_progress", "roundsAttempted": 1, "repairAdopted": false}}}
              """);
      assertThat(result).bodyText().doesNotContain("HARNESS-FINDING-TARGET");
      assertThat(get("/v1/views/21:3:ko:clue-board"))
          .bodyJson()
          .extractingPath("$.hallucination")
          .isNull();
    }

    /** 케이스 46·64 — 원어 형제의 판정·상태는 번역 행에만 실린다. */
    @Test
    @DisplayName("번역 행은 원어 형제의 판정·지적·상태를 싣고 원어 행은 null이다")
    void sourceAxisOnTranslationRowsOnly() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").status("validated").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "timeline")
          .status("draft")
          .harnessStopReason("k_reached")
          .proseInputHash("h-en")
          .insert(guideGen());
      ReviewFixtures.insertQualityReview(
          guideGen(),
          ANIME_ID,
          3,
          "en",
          "timeline",
          "h-en",
          "fail",
          "k_reached",
          "[{\"criterion\": \"a\", \"target\": \"t1\", \"reason\": \"r\", \"repair_note\": \"n\"},"
              + " {\"criterion\": \"b\", \"target\": \"t2\", \"reason\": \"r\", \"repair_note\": \"\"}]");
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board").insert(guideGen());

      MvcTestResult ko = get("/v1/views/21:3:ko:timeline");
      assertThat(ko)
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"sourceStatus": "draft",
               "sourceQuality": {"decision": "fail", "stopReason": "k_reached",
                 "findings": [{"criterion": "a", "target": "t1", "reason": "r", "repairNote": "n"},
                              {"criterion": "b", "target": "t2", "reason": "r", "repairNote": null}]}}
              """);

      MvcTestResult en = get("/v1/views/21:3:en:timeline");
      assertThat(en).bodyJson().extractingPath("$.sourceStatus").isNull();
      assertThat(en).bodyJson().extractingPath("$.sourceQuality").isNull();
      assertThat(en)
          .bodyJson()
          .extractingPath("$.quality")
          .isEqualTo(
              java.util.Map.of(
                  "decision",
                  "fail",
                  "stopReason",
                  "k_reached",
                  "findings",
                  List.of(
                      java.util.Map.of(
                          "criterion", "a", "target", "t1", "reason", "r", "repairNote", "n"),
                      mapWithNull("b", "t2"))));

      assertThat(get("/v1/views/21:3:ko:clue-board"))
          .as("원어 형제가 없는 번역 행은 상태가 null이다")
          .bodyJson()
          .extractingPath("$.sourceStatus")
          .isNull();
    }

    /** 케이스 48 — 누출 근거는 사실 문면으로 번역되고 좌표·발췌줄·사유 갈래는 실리지 않는다. */
    @Test
    @DisplayName("누출 사실 번역은 회차·원천·문면 세 키만 싣는다")
    void translatesForwardBleedEvidenceFacts() {
      ReviewFixtures.view(ANIME_ID, 1, "ko", "world-memo").quarantined().insert(guideGen());
      ReviewFixtures.insertReason(
          guideGen(),
          ANIME_ID,
          1,
          "ko",
          "world-memo",
          "forward_bleed",
          "delta_evidence",
          "{\"deltas\": [{\"delta_id\": \"d1\", \"episode_ordinal\": 1, \"evidence_valid\": true,"
              + " \"evidence\": [{\"future_ordinal\": 3, \"line\": 22, \"delta_claim\": \"claim-x\"},"
              + " {\"future_ordinal\": 3, \"line\": 40}]}]}");
      ReviewFixtures.insertSubtitleFact(guideGen(), ANIME_ID, 3, 22, "event", "조로가 합류한다");
      ReviewFixtures.insertSubtitleFact(guideGen(), ANIME_ID, 3, 40, "name_reveal", "본명이 드러난다");

      MvcTestResult result = get("/v1/views/21:1:ko:world-memo");

      assertThat(result)
          .bodyJson()
          .extractingPath("$.reasons.forwardBleed.evidenceFacts[*].content")
          .asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
          .containsExactlyInAnyOrder("조로가 합류한다", "본명이 드러난다");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.reasons.forwardBleed.evidenceFacts[0].source")
          .isEqualTo("subtitle");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.reasons.forwardBleed.evidence")
          .isEqualTo(
              List.of(
                  java.util.Map.of("line", 22, "futureOrdinal", 3, "evidenceValid", true),
                  java.util.Map.of("line", 40, "futureOrdinal", 3, "evidenceValid", true)));
      assertThat(result)
          .bodyText()
          .doesNotContain("delta_claim")
          .doesNotContain("deltaClaim")
          .doesNotContain("fact_type")
          .doesNotContain("claim-x");
    }

    /** 케이스 49 — 격리 근거는 계약 위반을 먼저 잇고 코드는 그대로다. */
    @Test
    @DisplayName("격리 사유는 계약 위반 메시지를 앞에 이은 한 목록이다")
    void mergesIsolationErrors() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline")
          .isolated("schema_reject")
          .insert(guideGen());
      ReviewFixtures.insertReason(
          guideGen(),
          ANIME_ID,
          3,
          "ko",
          "timeline",
          "isolation",
          "overlay_schema_reject",
          "{\"marker\": \"schema_reject\", \"contract_errors\": [\"view.summaryBase: required\"],"
              + " \"errors\": [\"overlay lane failed\"], \"overlay_failed\": true}");

      assertThat(get("/v1/views/21:3:ko:timeline"))
          .bodyJson()
          .isLenientlyEqualTo(
              """
              {"signals": {"isolation": true},
               "reasons": {"isolation": {"code": "overlay_schema_reject", "marker": "schema_reject",
                 "errors": ["view.summaryBase: required", "overlay lane failed"]}}}
              """);
    }

    /** 케이스 50 — 지적 목록의 {@code null}(기록 없음)과 {@code []}(지적 없음)는 다른 값이다. */
    @Test
    @DisplayName("품질 지적의 null은 보존하고 빈 배열은 빈 목록이다")
    void preservesNullFindings() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "ko", "clue-board")
          .harnessStopReason("pass")
          .proseInputHash("h-ko")
          .insert(guideGen());
      ReviewFixtures.insertQualityReview(
          guideGen(), ANIME_ID, 3, "ko", "clue-board", "h-ko", "pass", "pass", "[]");

      assertThat(get("/v1/views/21:3:ko:timeline"))
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"quality\": {\"decision\": null, \"stopReason\": null, \"findings\": null}}");
      assertThat(get("/v1/views/21:3:ko:clue-board"))
          .bodyJson()
          .isLenientlyEqualTo(
              "{\"quality\": {\"decision\": \"pass\", \"stopReason\": \"pass\", \"findings\": []}}");
    }

    /** 미소화 명령 수는 유형 불문으로 센다 — 승인 가드 재료다. */
    @Test
    @DisplayName("미소화 명령 수는 그 뷰 대상 명령을 유형 불문으로 센다")
    void countsPendingCommands() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline").insert(guideGen());
      OffsetDateTime at = OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "block_regen",
          ReviewFixtures.targetKey(ANIME_ID, 3, "ko", "timeline"),
          at);
      OverviewFixtures.insertOpenCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "soft_hide",
          ReviewFixtures.targetKey(ANIME_ID, 3, "ko", "timeline"),
          at);
      OverviewFixtures.insertFulfilledCommand(
          guideGen(),
          UUID.randomUUID(),
          ANIME_ID,
          "retranslate",
          ReviewFixtures.targetKey(ANIME_ID, 3, "ko", "timeline"),
          at);

      assertThat(get("/v1/views/21:3:ko:timeline"))
          .bodyJson()
          .extractingPath("$.pendingCommandCount")
          .isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("인물 이미지")
  class CharacterImages {

    private static final String KEY = "character/21/21:character:levi.d8ee6604c5c51dc5.img";

    private static final String PAYLOAD =
        """
        {"view": {"imageMode": "image", "characters": [
          {"name": "리바이", "image": "%s"},
          {"name": "한지"}]}}
        """
            .formatted(KEY);

    /** 키를 그대로 내면 브라우저가 어드민 웹 기준 상대 경로로 읽어 SPA 폴백 HTML을 이미지로 받는다. */
    @Test
    @DisplayName("상세와 판 본문 모두 인물 이미지 키에 에셋 도메인을 붙여 싣는다")
    void resolvesImagesInDetailAndVersion() {
      ReviewFixtures.view(ANIME_ID, 3, "ko", "character-graph").payload(PAYLOAD).insert(guideGen());

      MvcTestResult detail = get("/v1/views/21:3:ko:character-graph");
      MvcTestResult version = get("/v1/views/21:3:ko:character-graph/versions/1");

      for (MvcTestResult result : List.of(detail, version)) {
        assertThat(result).hasStatusOk();
        assertThat(result)
            .bodyJson()
            .extractingPath("$.payload.view.characters[0].image")
            .isEqualTo("https://asset.test/" + KEY);
        assertThat(result).bodyJson().doesNotHavePath("$.payload.view.characters[1].image");
      }
    }
  }

  @Nested
  @DisplayName("판 이력")
  class Versions {

    /** 케이스 13·44 — 목록은 본문 없이 최신 판부터이고 교정본 판만 사람 수정본 표시가 참이다. */
    @Test
    @DisplayName("판 이력은 본문 없이 최신 판부터 오고 교정본 판만 adminEdited가 참이다")
    void listsVersionsWithoutPayload() {
      for (int version = 1; version <= 6; version++) {
        ReviewFixtures.ViewBuilder builder =
            ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline")
                .payload("{\"view\": {\"note\": \"v%d\"}}".formatted(version));
        if (version == 4) {
          builder.adminEdited();
        }
        builder.insert(guideGen());
      }

      MvcTestResult result = get("/v1/views/21:3:ko:timeline/versions");

      assertThat(result).hasStatusOk();
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[*].version")
          .isEqualTo(List.of(6, 5, 4, 3, 2, 1));
      assertThat(result).bodyJson().extractingPath("$.items[0].isActive").isEqualTo(true);
      assertThat(result).bodyJson().extractingPath("$.items[1].isActive").isEqualTo(false);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[*].adminEdited")
          .isEqualTo(List.of(false, false, true, false, false, false));
      assertThat(result).bodyJson().extractingPath("$.items[0].createdAt").isNotNull();
      assertThat(result).bodyText().doesNotContain("payload").doesNotContain("\"note\"");
    }

    /** 케이스 14·15 — 고른 판의 본문만 단건으로 읽고, 없는 판은 부재다. */
    @Test
    @DisplayName("판 단건은 그 판의 본문을 내고 없는 판은 404다")
    void readsSingleVersionPayload() {
      for (int version = 1; version <= 3; version++) {
        ReviewFixtures.view(ANIME_ID, 3, "ko", "timeline")
            .payload("{\"view\": {\"note\": \"v%d\"}}".formatted(version))
            .insert(guideGen());
      }

      assertThat(get("/v1/views/21:3:ko:timeline/versions/2"))
          .hasStatusOk()
          .bodyJson()
          .isLenientlyEqualTo("{\"payload\": {\"view\": {\"note\": \"v2\"}}}");
      assertThat(get("/v1/views/21:3:ko:timeline/versions/99"))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
      assertThat(get("/v1/views/21:3:ko:timeline/versions/x"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
      assertThat(get("/v1/views/21:3:ko:clue-board/versions")).hasStatus(404);
    }
  }

  /** 케이스 42 — 개요 탭의 뷰 좁히기도 같은 파서를 탄다. */
  @Test
  @DisplayName("개요 탭의 뷰 키 좁히기 형식 위반도 같은 400 invalid-query다")
  void sharedParserOnOverviewSurface() {
    assertThat(get("/v1/anime/21/pending-commands?viewKey=21:ko"))
        .hasStatus(400)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("invalid-query");
  }

  private static java.util.Map<String, Object> mapWithNull(String criterion, String target) {
    java.util.Map<String, Object> finding = new java.util.HashMap<>();
    finding.put("criterion", criterion);
    finding.put("target", target);
    finding.put("reason", "r");
    finding.put("repairNote", null);
    return finding;
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(ACTOR, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
