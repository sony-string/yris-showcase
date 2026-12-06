package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.review.FactFixtures.Fact;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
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
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 목록 쓰기 — 실제 계약 뷰·적재 함수 위에서.
 *
 * <p>항목 지문·같은 키 수·대표 묶음은 계약 뷰가 산출하고, 교정값 형태는 적재 함수가 검사한다. 가짜를 세우면 서버가 그 둘을 잘못 읽거나 계약이 받지 않는 모양을 보내는
 * 자리가 검사되지 않으므로 원천 표에 사실을 심고 적재 결과를 명령 표에서 읽는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class FactCommandIT {

  private static final long ANIME_ID = 34L;
  private static final String GRAPH = "character-graph";
  private static final String SUMMARY = "episode-summary";
  private static final String ABILITY = "ability-table";
  private static final String EREN = "34:character:eren";
  private static final String REASON = "관계 감정이 반대로 뽑혔다";

  private static final String GRAPH_PAYLOAD =
      """
      {"characters": [{"entityId": "34:character:eren", "description": "Lead",
        "relations": [
          {"characterEntityId": "34:character:mikasa", "typeTag": ["friend"],
           "lineTag": "Affinity", "description": "Childhood friend"},
          {"characterEntityId": "34:character:armin", "typeTag": ["friend"],
           "lineTag": "Neutral", "description": "Best friend"}]}]}
      """;

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    FactFixtures.clear(guideGen());
    GuideGenJobFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("고치기")
  class Corrections {

    /** 케이스 14. */
    @Test
    @DisplayName("관계 두 개를 고치면 명령 두 건이 원어 대상 키·사실 경로·뷰의 지문·머리말을 싣고 적재된다")
    void correctsTwoItems() {
      graphFact(7);
      String digest0 = digest(7, "characters.0.relations.0");
      String digest1 = digest(7, "characters.0.relations.1");

      JsonNode body =
          ok(
              correct(
                  graphTarget(7),
                  List.of(
                      item("characters.0.relations.0", digest0, "{\"lineTag\": \"Hostility\"}"),
                      item(
                          "characters.0.relations.1",
                          digest1,
                          "{\"description\": \"Best friend and rival\"}")),
                  REASON));

      assertThat(body.get("commandIds").size()).isEqualTo(2);
      assertThat(body.get("replaced").size()).isZero();
      // 한 요청의 명령은 한 트랜잭션이라 적재 시각이 같다 — 응답의 식별자 순서(항목 순)로 찾는다.
      assertThat(commands()).hasSize(2);
      CommandRow first = command(UUID.fromString(body.get("commandIds").get(0).stringValue()));
      CommandRow second = command(UUID.fromString(body.get("commandIds").get(1).stringValue()));
      assertThat(json(first.targetKey()))
          .isEqualTo(
              json(
                  "{\"anime_id\": 34, \"boundary_n\": 7, \"lang\": \"en\", \"block_type\":"
                      + " \"character-graph\"}"));
      assertThat(json(first.correction()))
          .isEqualTo(
              json(
                  """
                  {"fold_key": "34:character:eren", "corrected_fields": {"lineTag": "Hostility"},
                   "episode_ordinal": 7, "fact_path": "characters.0.relations.0",
                   "item_digest": "%s"}
                  """
                      .formatted(digest0)));
      assertThat(first.reason())
          .startsWith("[원천 사실 고치기 · 사실 목록] 7화 · 인물 관계도 · 대상 34:character:eren")
          .contains(" · 항목 characters.0.relations.0 · lineTag: \"Affinity\" → \"Hostility\"")
          .endsWith(" | 사유: " + REASON);
      assertThat(json(second.correction()).get("item_digest").stringValue()).isEqualTo(digest1);
    }

    /** 케이스 15 — 규칙 위반은 쓰기 전에 걸린다. 적재 예외의 되돌림은 쓰기 빈을 감시하는 별도 클래스가 본다. */
    @Test
    @DisplayName("둘째 항목이 규칙을 어기면 명령은 0건이고 겹친 대기 명령도 그대로 열려 있다")
    void ruleViolationOnSecondItemWritesNothing() {
      graphFact(7);
      UUID pending =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 7, GRAPH),
              itemCorrection(7, "characters.0.relations.0", "{\"lineTag\": \"Mixed\"}"),
              "admin-other");

      MvcTestResult result =
          correct(
              graphTarget(7),
              List.of(
                  item(
                      "characters.0.relations.0",
                      digest(7, "characters.0.relations.0"),
                      "{\"lineTag\": \"Hostility\"}"),
                  item(
                      "characters.0.relations.1",
                      digest(7, "characters.0.relations.1"),
                      "{\"lineTag\": \"Love\"}")),
              REASON);

      assertProblem(result, 400, "field-not-editable");
      assertThat(commands()).extracting(CommandRow::commandId).containsExactly(pending);
      assertThat(commands().getFirst().canceled()).isFalse();
    }

    /** 화면은 원소에 없는 선택 칸을 빈 값으로 그리고 그 값으로 되돌림을 판정한다 — 서버도 빈 값을 «안 바뀜»으로 읽어야 한다. */
    @Test
    @DisplayName("원소에 없던 선택 칸을 빈 값으로 되돌려 보내면 적재 0건이고 대기 명령은 되돌림 사유로 취소된다")
    void emptyValueForAnAbsentFieldIsARevert() {
      String key = "34:deduction-board:scope-1";
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          6,
          "deduction-board",
          key,
          "{\"scope\": \"Who leaked\", \"columns\": {\"fact\": [{\"title\": \"Gate opened\"}]}}");
      String digest =
          FactFixtures.itemDigest(
              guideGen(), ANIME_ID, 6, "deduction-board", key, "columns.fact.0");
      UUID pending =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 6, "deduction-board"),
              ("{\"fold_key\": \"%s\", \"episode_ordinal\": 6, \"fact_path\": \"columns.fact.0\","
                      + " \"item_digest\": \"%s\", \"corrected_fields\": {\"detail\": \"X\"}}")
                  .formatted(key, digest),
              "admin-other");

      JsonNode body =
          ok(
              correct(
                  target(6, "deduction-board", key, 1),
                  List.of(
                      item(
                          "columns.fact.0",
                          digest,
                          "{\"title\": \"Gate opened\", \"detail\": \"\"}")),
                  null));

      assertThat(body.get("commandIds").size()).isZero();
      assertThat(body.get("replaced").get(0).get("commandId").stringValue())
          .isEqualTo(pending.toString());
      assertThat(command(pending).cancelReason()).isEqualTo("사실 목록에서 지금 값으로 되돌림");
    }

    /** 케이스 16. */
    @Test
    @DisplayName("같은 항목에 남의 대기 명령이 있으면 세션 행위자로 취소하고 응답에 남의 명령으로 싣는다")
    void replacesOtherAdminsCommand() {
      graphFact(7);
      UUID pending =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 7, GRAPH),
              itemCorrection(7, "characters.0.relations.0", "{\"lineTag\": \"Mixed\"}"),
              "admin-other");

      JsonNode body =
          ok(
              correct(
                  graphTarget(7),
                  List.of(
                      item(
                          "characters.0.relations.0",
                          digest(7, "characters.0.relations.0"),
                          "{\"lineTag\": \"Hostility\"}")),
                  REASON));

      JsonNode replaced = body.get("replaced").get(0);
      assertThat(replaced.get("commandId").stringValue()).isEqualTo(pending.toString());
      assertThat(replaced.get("mine").booleanValue()).isFalse();
      assertThat(replaced.get("actorName").stringValue()).isEqualTo("admin-other");
      assertThat(replaced.get("label").stringValue()).contains("7화", "인물 관계도");
      CommandRow canceled = command(pending);
      assertThat(canceled.canceled()).isTrue();
      assertThat(canceled.canceledBy()).isEqualTo(AdminSessionTestSupport.ACCOUNT_ID);
      assertThat(canceled.cancelReason()).isEqualTo("사실 목록에서 같은 범위의 새 명령으로 교체");
      assertThat(command(UUID.fromString(body.get("commandIds").get(0).stringValue())).reason())
          .contains(" · 대신한 명령 1건 | 사유: ");
    }

    /** 케이스 18. */
    @Test
    @DisplayName("대기 값을 지금 값으로 되돌려 저장하면 적재는 0건이고 대기 명령만 되돌림 사유로 취소된다")
    void revertCancelsPendingWithoutEnqueue() {
      graphFact(7);
      UUID pending =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 7, GRAPH),
              itemCorrection(7, "characters.0.relations.0", "{\"lineTag\": \"Hostility\"}"),
              AdminSessionTestSupport.ACCOUNT_ID);

      JsonNode body =
          ok(
              correct(
                  graphTarget(7),
                  List.of(
                      item(
                          "characters.0.relations.0",
                          digest(7, "characters.0.relations.0"),
                          "{\"lineTag\": \"Affinity\", \"description\": \"Childhood friend\"}")),
                  null));

      assertThat(body.get("commandIds").size()).isZero();
      assertThat(body.get("replaced").get(0).get("mine").booleanValue()).isTrue();
      assertThat(commands()).hasSize(1);
      assertThat(command(pending).cancelReason()).isEqualTo("사실 목록에서 지금 값으로 되돌림");
    }

    /** 케이스 19. */
    @Test
    @DisplayName("지문이 다르거나 경로·사실이 없으면 404 fact-not-found이고 명령은 0건이다")
    void staleDigestOrMissingPath() {
      graphFact(7);
      String stale = "0".repeat(64);

      assertProblem(
          correct(
              graphTarget(7),
              List.of(item("characters.0.relations.0", stale, "{\"lineTag\": \"Hostility\"}")),
              REASON),
          404,
          "fact-not-found");
      assertProblem(
          correct(
              graphTarget(7),
              List.of(item("characters.0.relations.9", stale, "{\"lineTag\": \"Hostility\"}")),
              REASON),
          404,
          "fact-not-found");
      assertProblem(
          correct(
              target(8, GRAPH, EREN, 1),
              List.of(item("characters.0.relations.0", stale, "{\"lineTag\": \"Hostility\"}")),
              REASON),
          404,
          "fact-not-found");
      assertThat(commands()).isEmpty();
    }

    /** 케이스 21. */
    @Test
    @DisplayName("참조 칸·항목 배열·목록 밖 값·문자열 typeTag·빈 글은 field-not-editable, 한글은 invalid-request")
    void rejectsByFieldRules() {
      graphFact(7);
      String relation = "characters.0.relations.0";
      String relationDigest = digest(7, relation);
      String character = "characters.0";
      String characterDigest = digest(7, character);

      for (String fields :
          List.of(
              "{\"characterEntityId\": \"34:character:levi\"}",
              "{\"lineTag\": \"Love\"}",
              "{\"typeTag\": \"friend\"}",
              "{\"description\": \"  \"}")) {
        assertProblem(
            correct(graphTarget(7), List.of(item(relation, relationDigest, fields)), REASON),
            400,
            "field-not-editable");
      }
      assertProblem(
          correct(
              graphTarget(7),
              List.of(item(character, characterDigest, "{\"relations\": []}")),
              REASON),
          400,
          "field-not-editable");
      assertProblem(
          correct(
              graphTarget(7),
              List.of(item(relation, relationDigest, "{\"description\": \"소꿉친구\"}")),
              REASON),
          400,
          "invalid-request");
      assertThat(commands()).isEmpty();
    }

    /** 케이스 22 앞쪽 — 고치기 사유는 선택이다. */
    @Test
    @DisplayName("고치기는 사유가 없어도 200이고 머리말 끝이 「(없음)」이다")
    void correctionReasonIsOptional() {
      graphFact(7);

      ok(
          correct(
              graphTarget(7),
              List.of(
                  item(
                      "characters.0.relations.0",
                      digest(7, "characters.0.relations.0"),
                      "{\"lineTag\": \"Hostility\"}")),
              "  "));

      assertThat(commands().getFirst().reason()).endsWith(" | 사유: (없음)");
    }

    /** 케이스 39c. */
    @Test
    @DisplayName("목록 밖 옛 typeTag를 그대로 둔 채 설명만 바꾸면 200이고 바뀐 필드만 실린다")
    void stripsUnchangedFieldsBeforeRules() {
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          7,
          GRAPH,
          EREN,
          """
          {"characters": [{"entityId": "34:character:eren", "description": "Lead",
            "relations": [{"characterEntityId": "34:character:reiner", "typeTag": ["rival"],
                           "lineTag": "Hostility", "description": "Old"}]}]}
          """);

      ok(
          correct(
              graphTarget(7),
              List.of(
                  item(
                      "characters.0.relations.0",
                      digest(7, "characters.0.relations.0"),
                      "{\"typeTag\": [\"rival\"], \"lineTag\": \"Hostility\","
                          + " \"description\": \"Former comrade\"}")),
              REASON));

      assertThat(json(commands().getFirst().correction()).get("corrected_fields"))
          .isEqualTo(json("{\"description\": \"Former comrade\"}"));
    }

    /** 케이스 39b — 사실 자체(빈 경로)와 항목은 다른 자리다. */
    @Test
    @DisplayName("사실 자체 고치기와 항목 고치기·항목 삭제는 공존하고, 사실 자체끼리는 교체, 회차 사실 삭제는 사실 자체 대기를 거둔다")
    void rootAndItemsCoexist() {
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          5,
          SUMMARY,
          "34:summary:5",
          """
          {"synopsisText": "Old synopsis",
           "summaryBase": [{"title": "A", "description": "a"}, {"title": "B", "description": "b"}]}
          """);
      FactTarget fact = target(5, SUMMARY, "34:summary:5", 1);
      UUID pendingRoot =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 5, SUMMARY),
              "{\"fold_key\": \"34:summary:5\", \"episode_ordinal\": 5,"
                  + " \"corrected_fields\": {\"synopsisText\": \"Pending\"}}",
              "admin-other");
      String item0 =
          FactFixtures.itemDigest(
              guideGen(), ANIME_ID, 5, SUMMARY, "34:summary:5", "summaryBase.0");

      JsonNode itemOnly =
          ok(correct(fact, List.of(item("summaryBase.0", item0, "{\"title\": \"A2\"}")), REASON));
      assertThat(itemOnly.get("replaced").size()).as("사실 자체 대기 + 새 항목 고치기").isZero();

      UUID pendingRemoval =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 5, SUMMARY),
              ("{\"fold_key\": \"34:summary:5\", \"episode_ordinal\": 5, \"fact_path\":"
                      + " \"summaryBase.1\", \"item_digest\": \"%s\", \"remove\": true}")
                  .formatted(
                      FactFixtures.itemDigest(
                          guideGen(), ANIME_ID, 5, SUMMARY, "34:summary:5", "summaryBase.1")),
              "admin-other");
      JsonNode root =
          ok(correct(fact, List.of(item("", null, "{\"synopsisText\": \"New\"}")), REASON));
      assertThat(root.get("replaced"))
          .as("항목 삭제 대기 + 새 사실 자체 고치기는 공존, 사실 자체끼리는 교체")
          .extracting(node -> node.get("commandId").stringValue())
          .containsExactly(pendingRoot.toString());
      assertThat(command(pendingRemoval).canceled()).isFalse();

      JsonNode removal = ok(remove("fact", fact, null, null, REASON));
      assertThat(removal.get("replaced"))
          .as("회차 사실 삭제는 사실 자체 대기·항목 고치기 대기·항목 삭제 대기를 모두 거둔다")
          .extracting(node -> node.get("commandId").stringValue())
          .contains(root.get("commandIds").get(0).stringValue(), pendingRemoval.toString());
    }

    /** 사실 자체 고치기의 교정값에는 경로·지문이 없다. */
    @Test
    @DisplayName("사실 자체 고치기는 접기 키·바뀐 필드·회차만 싣는다")
    void rootCorrectionShape() {
      FactFixtures.insertActiveFact(
          guideGen(), ANIME_ID, 5, SUMMARY, "34:summary:5", "{\"synopsisText\": \"Old\"}");

      ok(
          correct(
              target(5, SUMMARY, "34:summary:5", 1),
              List.of(item("", null, "{\"synopsisText\": \"New\"}")),
              REASON));

      CommandRow command = commands().getFirst();
      assertThat(json(command.correction()))
          .isEqualTo(
              json(
                  "{\"fold_key\": \"34:summary:5\", \"corrected_fields\": {\"synopsisText\":"
                      + " \"New\"}, \"episode_ordinal\": 5}"));
      assertThat(command.reason())
          .contains("5화 · 회차별 요약 · 대상 34:summary:5 · 사실 자체 · synopsisText:");
    }
  }

  @Nested
  @DisplayName("겹침")
  class Overlaps {

    /** 케이스 17. */
    @Test
    @DisplayName("회차 사실 삭제·대상 전체 삭제·합쳐진 키의 대상 삭제 대기는 취소되고 다른 항목 대기는 남는다")
    void overlapScopes() {
      FactFixtures.insertEntity(guideGen(), ANIME_ID, EREN, "character");
      FactFixtures.insertEntity(guideGen(), ANIME_ID, "34:character:eren-old", "character");
      FactFixtures.merge(guideGen(), "34:character:eren-old", EREN);
      graphFact(7);
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          3,
          GRAPH,
          "34:character:eren-old",
          "{\"characters\": [{\"entityId\": \"34:character:eren-old\", \"description\": \"Boy\"}]}");
      String graphKey = FactFixtures.targetKey(ANIME_ID, 7, GRAPH);
      UUID factRemoval =
          FactFixtures.enqueue(
              guideGen(),
              graphKey,
              "{\"fold_key\": \"34:character:eren\", \"episode_ordinal\": 7, \"remove\": true}",
              "admin-other");
      UUID otherItem =
          FactFixtures.enqueue(
              guideGen(),
              graphKey,
              itemCorrection(7, "characters.0.relations.1", "{\"lineTag\": \"Mixed\"}"),
              "admin-other");
      UUID subjectRemoval =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 9, GRAPH),
              "{\"fold_key\": \"34:character:eren\", \"remove\": true}",
              "admin-other");
      UUID mergedSubjectRemoval =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 9, GRAPH),
              "{\"fold_key\": \"34:character:eren-old\", \"remove\": true}",
              "admin-other");

      JsonNode body =
          ok(
              correct(
                  graphTarget(7),
                  List.of(
                      item(
                          "characters.0.relations.0",
                          digest(7, "characters.0.relations.0"),
                          "{\"lineTag\": \"Hostility\"}")),
                  REASON));

      assertThat(body.get("replaced"))
          .extracting(node -> node.get("commandId").stringValue())
          .containsExactly(
              factRemoval.toString(), subjectRemoval.toString(), mergedSubjectRemoval.toString());
      assertThat(command(otherItem).canceled()).isFalse();
      assertThat(command(UUID.fromString(body.get("commandIds").get(0).stringValue())).reason())
          .contains(" · 대신한 명령 3건");
    }

    /** 같은 값의 원소가 한 배열에 둘이면(추출 중복) 지문이 같다 — 지문으로 견주면 한 사본의 삭제 대기가 다른 사본의 고치기에 취소된다. */
    @Test
    @DisplayName("같은 값 사본 둘 중 하나의 삭제 대기는 다른 사본 고치기와 겹치지 않아 그대로 남는다")
    void duplicateCopiesDoNotReplaceEachOther() {
      String row =
          "{\"userEntityId\": \"34:character:eren\", \"ability\": \"Titan\", \"description\": \"d\"}";
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          4,
          ABILITY,
          "34:ability:titan",
          "{\"rows\": [%s, %s]}".formatted(row, row));
      String digest = abilityDigest("rows.1");
      assertThat(abilityDigest("rows.0")).isEqualTo(digest);
      UUID pending =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 4, ABILITY),
              ("{\"fold_key\": \"34:ability:titan\", \"episode_ordinal\": 4, \"fact_path\":"
                      + " \"rows.1\", \"item_digest\": \"%s\", \"remove\": true}")
                  .formatted(digest),
              "admin-other");

      JsonNode body =
          ok(
              correct(
                  abilityTarget(),
                  List.of(item("rows.0", digest, "{\"description\": \"Shifts into a titan\"}")),
                  REASON));

      assertThat(body.get("replaced").size()).isZero();
      assertThat(command(pending).canceled()).isFalse();
      assertThat(commands()).hasSize(2);
    }

    /** 케이스 39e. */
    @Test
    @DisplayName("회차 사실 삭제 대기 하나가 두 항목 고치기와 겹치면 한 번만 취소되고 replaced도 한 건이다")
    void oneCommandOverlappingTwoItemsIsCanceledOnce() {
      graphFact(7);
      UUID factRemoval =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 7, GRAPH),
              "{\"fold_key\": \"34:character:eren\", \"episode_ordinal\": 7, \"remove\": true}",
              "admin-other");

      JsonNode body =
          ok(
              correct(
                  graphTarget(7),
                  List.of(
                      item(
                          "characters.0.relations.0",
                          digest(7, "characters.0.relations.0"),
                          "{\"lineTag\": \"Hostility\"}"),
                      item(
                          "characters.0.relations.1",
                          digest(7, "characters.0.relations.1"),
                          "{\"lineTag\": \"Mixed\"}")),
                  REASON));

      assertThat(body.get("replaced").size()).isEqualTo(1);
      assertThat(body.get("replaced").get(0).get("commandId").stringValue())
          .isEqualTo(factRemoval.toString());
      assertThat(commands()).filteredOn(CommandRow::canceled).hasSize(1);
      assertThat(commands()).filteredOn(row -> !row.canceled()).hasSize(2);
    }
  }

  @Nested
  @DisplayName("같은 키·읽기 전용·접미 키")
  class Guards {

    /** 케이스 20. */
    @Test
    @DisplayName("같은 키가 한 회차에 둘이면 고치기·회차·항목 삭제는 409이고 대상 전체 삭제는 200이다")
    void ambiguousKey() {
      FactFixtures.insertActiveFacts(
          guideGen(),
          ANIME_ID,
          7,
          GRAPH,
          List.of(
              Fact.of(EREN, GRAPH_PAYLOAD),
              Fact.of(
                  EREN,
                  "{\"characters\": [{\"entityId\": \"34:character:eren\", \"description\": \"Twin\"}]}")));
      String relation = "characters.0.relations.0";
      String relationDigest = digest(7, relation);

      assertProblem(
          correct(
              graphTarget(7),
              List.of(item(relation, relationDigest, "{\"lineTag\": \"Hostility\"}")),
              REASON),
          409,
          "fact-ambiguous");
      assertProblem(remove("fact", graphTarget(7), null, null, REASON), 409, "fact-ambiguous");
      assertProblem(
          remove("item", graphTarget(7), relation, relationDigest, REASON), 409, "fact-ambiguous");
      assertThat(commands()).isEmpty();

      ok(remove("subject", graphTarget(7), null, null, REASON));
      assertThat(commands()).hasSize(1);
    }

    /** 케이스 25. */
    @Test
    @DisplayName("재개전 접미 키 삭제는 400 invalid-request, 수집 곡이 든 대상 전체 삭제는 400 field-not-editable")
    void suffixKeyAndReadOnlySubject() {
      assertProblem(
          remove("fact", target(4, "battle-record", "34:battle:1#2", 1), null, null, REASON),
          400,
          "invalid-request");

      String song = "{\"music\": [{\"title\": \"Song\", \"type\": \"insert\"}]}";
      FactFixtures.insertActiveFact(
          guideGen(), ANIME_ID, 4, "music-releases", "34:music:song", song);
      FactFixtures.insertVersion(
          guideGen(),
          ANIME_ID,
          5,
          "music-releases",
          1,
          FactFixtures.COLLECTED,
          "bh-collected",
          List.of(Fact.of("34:music:song", song)),
          true);

      assertProblem(
          remove("subject", target(4, "music-releases", "34:music:song", 1), null, null, REASON),
          400,
          "field-not-editable");
      assertProblem(
          remove("fact", target(5, "music-releases", "34:music:song", 1), null, null, REASON),
          400,
          "field-not-editable");
      assertThat(commands()).isEmpty();
    }
  }

  @Nested
  @DisplayName("지우기")
  class Removals {

    /** 케이스 22 뒤쪽. */
    @Test
    @DisplayName("지우기는 사유가 필수다")
    void removalRequiresReason() {
      graphFact(7);

      assertProblem(remove("fact", graphTarget(7), null, null, " "), 400, "invalid-request");
      assertThat(commands()).isEmpty();
    }

    /** 케이스 23·26. */
    @Test
    @DisplayName("항목·회차 사실·대상 전체 삭제는 계약 형태 검사를 통과하고 대상 전체는 진행·마지막 활성 회차 중 큰 경계다")
    void removalShapes() {
      GuideGenJobFixtures.insertSucceededJob(guideGen(), ANIME_ID, 12);
      graphFact(7);
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          15,
          GRAPH,
          EREN,
          "{\"characters\": [{\"entityId\": \"34:character:eren\", \"description\": \"Later\"}]}");
      String relation = "characters.0.relations.1";
      String relationDigest = digest(7, relation);

      ok(remove("item", graphTarget(7), relation, relationDigest, REASON));
      ok(remove("fact", target(15, GRAPH, EREN, 1), null, null, REASON));
      ok(remove("subject", graphTarget(7), null, null, REASON));

      List<CommandRow> commands = commands();
      assertThat(json(commands.get(0).correction()))
          .isEqualTo(
              json(
                  ("{\"fold_key\": \"34:character:eren\", \"remove\": true, \"episode_ordinal\": 7,"
                          + " \"fact_path\": \"%s\", \"item_digest\": \"%s\"}")
                      .formatted(relation, relationDigest)));
      assertThat(commands.get(0).reason())
          .startsWith("[항목 삭제 · 사실 목록] 7화 · 인물 관계도 · 대상 34:character:eren")
          .contains(" · 항목 characters.0.relations.1");
      assertThat(json(commands.get(1).correction()))
          .isEqualTo(
              json(
                  "{\"fold_key\": \"34:character:eren\", \"remove\": true, \"episode_ordinal\":"
                      + " 15}"));
      assertThat(commands.get(1).reason()).startsWith("[회차 사실 삭제 · 사실 목록] 15화 · 인물 관계도");
      assertThat(json(commands.get(2).correction()))
          .isEqualTo(json("{\"fold_key\": \"34:character:eren\", \"remove\": true}"));
      assertThat(json(commands.get(2).targetKey()).get("boundary_n").intValue())
          .as("진행 12, 대상 마지막 회차 15")
          .isEqualTo(15);
      assertThat(commands.get(2).reason())
          .startsWith("[카드 삭제 · 사실 목록] 인물 관계도 · 대상 34:character:eren · 대상 경계 15화까지")
          .contains(" · 대신한 명령 2건");
    }

    /** 케이스 24. */
    @Test
    @DisplayName("하한 1인 배열의 마지막 원소(인물·능력 행)는 409 item-removal-below-bound다")
    void belowBound() {
      graphFact(7);
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          4,
          ABILITY,
          "34:ability:titan",
          "{\"rows\": [{\"userEntityId\": \"34:character:eren\", \"ability\": \"Titan\","
              + " \"description\": \"Shifts\"}]}");

      MvcTestResult character =
          remove("item", graphTarget(7), "characters.0", digest(7, "characters.0"), REASON);
      assertProblem(character, 409, "item-removal-below-bound");
      assertThat(body(character).get("nonRemovableItemPaths"))
          .isEqualTo(json("[\"characters.0\"]"));
      assertProblem(
          remove(
              "item",
              target(4, ABILITY, "34:ability:titan", 1),
              "rows.0",
              FactFixtures.itemDigest(
                  guideGen(), ANIME_ID, 4, ABILITY, "34:ability:titan", "rows.0"),
              REASON),
          409,
          "item-removal-below-bound");
      assertThat(commands()).isEmpty();
    }

    /** 케이스 39d. */
    @Test
    @DisplayName("원소 둘 중 하나·하한 없는 관계의 마지막 하나는 지울 수 있다")
    void aboveBound() {
      abilityRows(2);
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          7,
          GRAPH,
          EREN,
          """
          {"characters": [{"entityId": "34:character:eren", "description": "Lead",
            "relations": [{"characterEntityId": "34:character:mikasa", "typeTag": ["friend"],
                           "lineTag": "Affinity", "description": "Friend"}]}]}
          """);

      ok(remove("item", abilityTarget(), "rows.1", abilityDigest("rows.1"), REASON));
      ok(
          remove(
              "item",
              graphTarget(7),
              "characters.0.relations.0",
              digest(7, "characters.0.relations.0"),
              REASON));
      assertThat(commands()).hasSize(2);
    }

    /** 케이스 39h. */
    @Test
    @DisplayName("형제 원소 삭제가 대기 중이면 남은 원소 삭제는 409이고, 같은 원소를 다시 지우는 요청은 그 대기를 거두고 200이다")
    void pendingSiblingRemoval() {
      abilityRows(2);
      UUID pending =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 4, ABILITY),
              ("{\"fold_key\": \"34:ability:titan\", \"episode_ordinal\": 4, \"fact_path\":"
                      + " \"rows.0\", \"item_digest\": \"%s\", \"remove\": true}")
                  .formatted(abilityDigest("rows.0")),
              "admin-other");

      MvcTestResult sibling =
          remove("item", abilityTarget(), "rows.1", abilityDigest("rows.1"), REASON);
      assertProblem(sibling, 409, "item-removal-below-bound");
      assertThat(body(sibling).get("nonRemovableItemPaths")).isEqualTo(json("[\"rows.1\"]"));

      JsonNode same =
          ok(remove("item", abilityTarget(), "rows.0", abilityDigest("rows.0"), REASON));
      assertThat(same.get("replaced").get(0).get("commandId").stringValue())
          .isEqualTo(pending.toString());
    }
  }

  private void graphFact(int episode) {
    FactFixtures.insertActiveFact(guideGen(), ANIME_ID, episode, GRAPH, EREN, GRAPH_PAYLOAD);
  }

  private void abilityRows(int count) {
    StringBuilder rows = new StringBuilder("{\"rows\": [");
    for (int index = 0; index < count; index++) {
      rows.append(index == 0 ? "" : ", ")
          .append(
              ("{\"userEntityId\": \"34:character:eren\", \"ability\": \"Power %d\","
                      + " \"description\": \"d\"}")
                  .formatted(index));
    }
    FactFixtures.insertActiveFact(
        guideGen(), ANIME_ID, 4, ABILITY, "34:ability:titan", rows.append("]}").toString());
  }

  private FactTarget abilityTarget() {
    return target(4, ABILITY, "34:ability:titan", 1);
  }

  private String abilityDigest(String path) {
    return FactFixtures.itemDigest(guideGen(), ANIME_ID, 4, ABILITY, "34:ability:titan", path);
  }

  private String digest(int episode, String path) {
    return FactFixtures.itemDigest(guideGen(), ANIME_ID, episode, GRAPH, EREN, path);
  }

  private String itemCorrection(int episode, String path, String fields) {
    return ("{\"fold_key\": \"34:character:eren\", \"episode_ordinal\": %d, \"fact_path\": \"%s\","
            + " \"item_digest\": \"%s\", \"corrected_fields\": %s}")
        .formatted(episode, path, digest(episode, path), fields);
  }

  private static FactTarget graphTarget(int episode) {
    return target(episode, GRAPH, EREN, 1);
  }

  private static FactTarget target(int episode, String block, String foldKey, int ordinal) {
    return new FactTarget(episode, block, foldKey, ordinal);
  }

  private static String item(String path, String digest, String fields) {
    return digest == null
        ? "{\"path\": \"%s\", \"fields\": %s}".formatted(path, fields)
        : "{\"path\": \"%s\", \"digest\": \"%s\", \"fields\": %s}".formatted(path, digest, fields);
  }

  private MvcTestResult correct(FactTarget fact, List<String> items, String reason) {
    String body =
        "{\"fact\": %s, \"items\": [%s]%s}"
            .formatted(
                fact.json(),
                String.join(", ", items),
                reason == null ? "" : ", \"reason\": " + objectMapper.writeValueAsString(reason));
    return post("/v1/anime/{animeId}/facts/corrections", body);
  }

  private MvcTestResult remove(
      String unit, FactTarget fact, String itemPath, String itemDigest, String reason) {
    StringBuilder body =
        new StringBuilder("{\"unit\": \"%s\", \"fact\": %s".formatted(unit, fact.json()));
    if (itemPath != null) {
      body.append(", \"itemPath\": \"%s\", \"itemDigest\": \"%s\"".formatted(itemPath, itemDigest));
    }
    if (reason != null) {
      body.append(", \"reason\": ").append(objectMapper.writeValueAsString(reason));
    }
    return post("/v1/anime/{animeId}/facts/removals", body.append('}').toString());
  }

  private MvcTestResult post(String uri, String body) {
    return mvc.post()
        .uri(uri, ANIME_ID)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  private JsonNode ok(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return body(result);
  }

  private void assertProblem(MvcTestResult result, int status, String slug) {
    assertThat(result).hasStatus(status);
    assertThat(body(result).get("type").stringValue()).endsWith(slug);
  }

  private JsonNode body(MvcTestResult result) {
    return objectMapper.readTree(
        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
  }

  private JsonNode json(String raw) {
    return objectMapper.readTree(raw);
  }

  private List<CommandRow> commands() {
    return guideGen()
        .sql(
            """
            SELECT command_id, target_key::text AS target_key, correction::text AS correction,
                   reason, canceled_at IS NOT NULL AS canceled, canceled_by, cancel_reason
              FROM review_command
             WHERE anime_id = :animeId
             ORDER BY created_at, command_id
            """)
        .param("animeId", ANIME_ID)
        .query(
            (rs, rowNum) ->
                new CommandRow(
                    rs.getObject("command_id", UUID.class),
                    rs.getString("target_key"),
                    rs.getString("correction"),
                    rs.getString("reason"),
                    rs.getBoolean("canceled"),
                    rs.getString("canceled_by"),
                    rs.getString("cancel_reason")))
        .list();
  }

  private CommandRow command(UUID commandId) {
    return commands().stream()
        .filter(row -> row.commandId().equals(commandId))
        .findFirst()
        .orElseThrow();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }

  /** 요청의 사실 지목. */
  private record FactTarget(int episode, String block, String foldKey, int ordinal) {

    String json() {
      return "{\"episode\": %d, \"block\": \"%s\", \"foldKey\": \"%s\", \"ordinal\": %d}"
          .formatted(episode, block, foldKey, ordinal);
    }
  }

  /** 명령 표 한 줄. */
  private record CommandRow(
      UUID commandId,
      String targetKey,
      String correction,
      String reason,
      boolean canceled,
      String canceledBy,
      String cancelReason) {}
}
