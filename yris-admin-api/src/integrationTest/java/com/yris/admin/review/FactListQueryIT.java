package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.review.FactFixtures.Fact;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 목록 조회 — <strong>실제 계약 뷰 위에서</strong>.
 *
 * <p>대표 키·순번·항목 지문·위험 상태·사용처 종류는 계약 뷰가 산출한다. 가짜를 세우면 서버가 그 산출을 잘못 읽는 자리가 검사되지 않으므로 원천 표에 사실을 심고 뷰가
 * 낸 값을 그대로 읽는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class FactListQueryIT {

  private static final long ANIME_ID = 31L;
  private static final String GRAPH = "character-graph";
  private static final String TIMELINE = "timeline";

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    FactFixtures.clear(guideGen());
    ReviewFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("쪽 나누기·정렬")
  class Paging {

    /** 케이스 1 — 대상 70개, 위험 5개. */
    @Test
    @DisplayName("위험 대상이 먼저 오고 세 쪽을 돌면 대상이 빠짐·겹침 없이 한 번씩 나오며 마지막 커서는 null이다")
    void walksThreePagesRiskFirst() {
      for (int episode = 1; episode <= 7; episode++) {
        List<Fact> facts = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
          facts.add(Fact.of(timelineKey(episode, index), timelinePayload(episode, index)));
        }
        String bodyHash =
            FactFixtures.insertActiveFacts(guideGen(), ANIME_ID, episode, TIMELINE, facts);
        if (episode == 7) {
          for (int index = 0; index < 5; index++) {
            FactFixtures.insertScore(
                guideGen(),
                ANIME_ID,
                FactFixtures.deltaId(
                    ANIME_ID, episode, TIMELINE, timelineKey(episode, index), bodyHash),
                true,
                false,
                false);
          }
        }
      }

      List<String> seen = new ArrayList<>();
      String cursor = null;
      List<JsonNode> pages = new ArrayList<>();
      do {
        JsonNode page =
            json(
                facts(
                    "/v1/anime/{animeId}/facts?size=30"
                        + (cursor == null ? "" : "&cursor=" + cursor)));
        pages.add(page);
        page.get("subjects").forEach(subject -> seen.add(subject.get("subjectKey").stringValue()));
        cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").stringValue();
      } while (cursor != null);

      assertThat(pages).hasSize(3);
      assertThat(seen).hasSize(70).doesNotHaveDuplicates();
      List<JsonNode> first = new ArrayList<>();
      pages.getFirst().get("subjects").forEach(first::add);
      assertThat(first.subList(0, 5)).allMatch(subject -> subject.get("hasRisk").booleanValue());
      assertThat(first.get(5).get("hasRisk").booleanValue()).isFalse();
      assertThat(first.subList(0, 5))
          .as("위험 대상끼리는 첫 회차·대표 키 순")
          .extracting(subject -> subject.get("subjectKey").stringValue())
          .containsExactly(
              timelineKey(7, 0),
              timelineKey(7, 1),
              timelineKey(7, 2),
              timelineKey(7, 3),
              timelineKey(7, 4));
      assertThat(first.get(5).get("firstEpisode").intValue()).isEqualTo(1);
    }

    /** 케이스 3 — 형식 위반은 전부 조회 파라미터 위반이다. */
    @Test
    @DisplayName("회차 0·쪽 크기 51·모르는 위험·깨진 커서는 400 invalid-query다")
    void rejectsMalformedParameters() {
      for (String query :
          List.of("episode=0", "size=51", "risk=whatever", "cursor=***", "size=abc", "block=")) {
        assertThat(facts("/v1/anime/{animeId}/facts?" + query))
            .as(query)
            .hasStatus(400)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-query");
      }
    }

    /** 케이스 4 — 없는 작품은 오류가 아니라 빈 목록이다. */
    @Test
    @DisplayName("등록되지 않은 작품은 200 빈 목록이다")
    void unknownAnimeIsEmpty() {
      JsonNode body = json(get("/v1/anime/999999/facts"));

      assertThat(body.get("subjects").size()).isZero();
      assertThat(body.get("nextCursor").isNull()).isTrue();
      assertThat(body.get("summary").get("pendingSourceCommandCount").longValue()).isZero();
    }
  }

  @Nested
  @DisplayName("거름·대상 고르기")
  class Filters {

    /** 케이스 2 — 회차·블록·위험은 사실을 거르고, 대상 고르기는 저장 키나 대표 키로 대상을 통째로 고른다. */
    @Test
    @DisplayName("회차·블록·위험 거름은 사실을 거르고 대상 고르기는 합쳐진 저장 키로도 대상을 통째로 고른다")
    void filtersFactsAndPicksWholeSubjects() {
      seedMergedCharacter();
      String bodyHash =
          FactFixtures.insertActiveFact(
              guideGen(), ANIME_ID, 3, TIMELINE, "31:timeline:wall", timelinePayload(3, 0));
      FactFixtures.insertScore(
          guideGen(),
          ANIME_ID,
          FactFixtures.deltaId(ANIME_ID, 3, TIMELINE, "31:timeline:wall", bodyHash),
          false,
          true,
          false);

      assertThat(subjectKeys(json(facts("/v1/anime/{animeId}/facts?episode=3"))))
          .containsExactly("31:timeline:wall", "31:character:armin");
      assertThat(subjectKeys(json(facts("/v1/anime/{animeId}/facts?block=timeline"))))
          .containsExactly("31:timeline:wall");
      assertThat(subjectKeys(json(facts("/v1/anime/{animeId}/facts?risk=flagged"))))
          .containsExactly("31:timeline:wall");
      assertThat(subjectKeys(json(facts("/v1/anime/{animeId}/facts?risk=not_scored"))))
          .containsExactly("31:character:eren", "31:character:armin");

      JsonNode byStoredKey = json(facts("/v1/anime/{animeId}/facts?subject=31:character:eren-old"));
      assertThat(subjectKeys(byStoredKey)).containsExactly("31:character:eren");
      JsonNode eren = byStoredKey.get("subjects").get(0);
      assertThat(eren.get("foldKeys").toString())
          .isEqualTo("[\"31:character:eren\",\"31:character:eren-old\"]");
      assertThat(eren.get("facts").size()).as("대표 묶음의 사실 전부").isEqualTo(2);
      assertThat(subjectKeys(json(facts("/v1/anime/{animeId}/facts?subject=31:character:eren"))))
          .containsExactly("31:character:eren");
    }

    /** 케이스 5 — 수집 묶음의 삽입곡은 목록에서 빠지고 수가 요약에 실린다. LLM이 뽑은 곡은 남는다. */
    @Test
    @DisplayName("수집 삽입곡 사실은 빠져 요약 수로만 나오고 LLM 삽입곡 사실은 남는다")
    void hidesCollectedSongs() {
      String llm = "{\"music\": [{\"title\": \"LLM Song\", \"type\": \"insert\"}]}";
      String collected = "{\"music\": [{\"title\": \"Collected Song\", \"type\": \"op\"}]}";
      FactFixtures.insertVersion(
          guideGen(),
          ANIME_ID,
          4,
          "music-releases",
          1,
          FactFixtures.EXTRACTED,
          "bh-1",
          List.of(Fact.of("31:music:llm", llm)),
          false);
      FactFixtures.insertVersion(
          guideGen(),
          ANIME_ID,
          4,
          "music-releases",
          2,
          FactFixtures.COLLECTED,
          "bh-2",
          List.of(Fact.of("31:music:llm", llm), Fact.of("31:music:collected", collected)),
          true);

      JsonNode body = json(facts("/v1/anime/{animeId}/facts"));

      assertThat(subjectKeys(body)).containsExactly("31:music:llm");
      assertThat(body.get("summary").get("readOnlyHiddenCount").longValue()).isEqualTo(1);
      JsonNode fact = body.get("subjects").get(0).get("facts").get(0);
      assertThat(fact.get("origin").get("kind").stringValue()).isEqualTo("extracted");
      assertThat(fact.get("origin").get("version").intValue()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("사실 한 줄의 재료")
  class FactMaterial {

    /** 케이스 6 — 합쳐진 인물의 대표·원래 식별자 모두 이름표가 실린다. */
    @Test
    @DisplayName("이름표에 대표 키·원래 키·본문 참조 값이 모두 실리고 대상 한국어 이름표는 대표 키의 표기다")
    void carriesEntityNames() {
      seedMergedCharacter();

      JsonNode body = json(facts("/v1/anime/{animeId}/facts?block=character-graph"));

      JsonNode names = body.get("entityNames");
      assertThat(names.get("31:character:eren").get("ko").stringValue()).isEqualTo("에렌");
      assertThat(names.get("31:character:eren-old").get("en").stringValue()).isEqualTo("Eren Y.");
      assertThat(names.get("31:character:mikasa").get("ko").stringValue()).isEqualTo("미카사");
      JsonNode eren = body.get("subjects").get(0);
      assertThat(eren.get("subjectKey").stringValue()).isEqualTo("31:character:eren");
      assertThat(eren.get("labelEn").stringValue()).isEqualTo("Eren Yeager");
      assertThat(eren.get("labelKo").stringValue()).isEqualTo("에렌");
      JsonNode fact = eren.get("facts").get(0);
      assertThat(fact.get("editable").booleanValue()).isTrue();
      assertThat(fact.get("itemDigests").get("characters.0").stringValue()).hasSize(64);
      assertThat(fact.get("itemDigests").get("characters.0.relations.0").stringValue())
          .isEqualTo(
              FactFixtures.itemDigest(
                  guideGen(),
                  ANIME_ID,
                  1,
                  GRAPH,
                  "31:character:eren-old",
                  "characters.0.relations.0"));
      assertThat(fact.get("nonRemovableItemPaths").toString())
          .as("인물 배열은 하한 1이라 하나뿐인 인물은 항목 단위로 못 지운다")
          .isEqualTo("[\"characters.0\"]");
      assertThat(fact.get("risk").get("state").stringValue()).isEqualTo("not_scored");
    }

    /** 케이스 7 — 대기 명령은 범위마다 붙는 사실이 다르고, 요약 수는 붙지 않은 명령까지 센다. */
    @Test
    @DisplayName("항목·회차 사실·대상 전체·옛 명령이 범위대로 붙고 소화 실패가 실리며 요약은 전부 센다")
    void attachesPendingCommandsByScope() {
      seedMergedCharacter();
      String digest =
          FactFixtures.itemDigest(
              guideGen(), ANIME_ID, 2, GRAPH, "31:character:eren", "characters.0.relations.0");
      UUID item =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 2, GRAPH),
              """
              {"fold_key": "31:character:eren", "episode_ordinal": 2,
               "fact_path": "characters.0.relations.0", "item_digest": "%s",
               "corrected_fields": {"lineTag": "Hostility"}}
              """
                  .formatted(digest),
              "admin-example");
      UUID fact =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 3, GRAPH),
              "{\"fold_key\": \"31:character:armin\", \"episode_ordinal\": 3, \"remove\": true}",
              "admin-other");
      UUID subject =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 1, GRAPH),
              "{\"fold_key\": \"31:character:eren-old\", \"remove\": true}",
              "admin-example");
      UUID legacy =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 2, GRAPH),
              """
              {"fold_key": "31:character:eren", "episode_ordinal": 2, "fact_path": "characters.0",
               "corrected_fields": {"description": "x"}}
              """,
              "admin-example");
      FactFixtures.markDigestFailure(guideGen(), legacy, "CorrectionItemStale");

      JsonNode body = json(facts("/v1/anime/{animeId}/facts?block=character-graph"));

      assertThat(body.get("summary").get("pendingSourceCommandCount").longValue()).isEqualTo(4);
      assertThat(body.get("summary").get("failedSourceCommandCount").longValue()).isEqualTo(1);
      JsonNode eren = body.get("subjects").get(0).get("facts");
      assertThat(commandIds(eren.get(0)))
          .as("1화 원래 키 사실 — 대상 키 경계 1 이하의 대상 전체 삭제만")
          .containsExactly(subject.toString());
      assertThat(commandIds(eren.get(1)))
          .as("2화 대표 키 사실 — 경계 1 밖이라 대상 전체 삭제는 안 붙는다")
          .containsExactlyInAnyOrder(item.toString(), legacy.toString());
      JsonNode legacyRow = pendingOf(eren.get(1), legacy);
      assertThat(legacyRow.get("scope").stringValue()).isEqualTo("item");
      assertThat(legacyRow.get("digestFailure").get("kind").stringValue())
          .isEqualTo("CorrectionItemStale");
      assertThat(pendingOf(eren.get(1), item).get("correctedFields").get("lineTag").stringValue())
          .isEqualTo("Hostility");
      JsonNode armin = body.get("subjects").get(1).get("facts").get(0);
      JsonNode removal = pendingOf(armin, fact);
      assertThat(removal.get("scope").stringValue()).isEqualTo("fact");
      assertThat(removal.get("action").stringValue()).isEqualTo("remove");
      assertThat(removal.get("actorName").stringValue()).isEqualTo("admin-other");
    }

    /** 대표 키 지도는 거름과 무관한 작품 전체에서 — 거른 회차에 없는 병합된 옛 키도 대표 키를 찾아야 한다. */
    @Test
    @DisplayName("회차·위험으로 거른 목록에서도 병합된 옛 키로 걸린 대상 전체 삭제가 대표 키 사실에 붙는다")
    void subjectRemovalOnAMergedKeyAttachesUnderFilters() {
      seedMergedCharacter();
      UUID subject =
          FactFixtures.enqueue(
              guideGen(),
              FactFixtures.targetKey(ANIME_ID, 9, GRAPH),
              "{\"fold_key\": \"31:character:eren-old\", \"remove\": true}",
              "admin-example");

      for (String uri :
          List.of(
              "/v1/anime/{animeId}/facts?episode=2",
              "/v1/anime/{animeId}/facts?episode=2&risk=not_scored",
              "/v1/anime/{animeId}/facts?block=character-graph&episode=2")) {
        JsonNode body = json(facts(uri));
        assertThat(subjectKeys(body)).as(uri).containsExactly("31:character:eren");
        JsonNode facts = body.get("subjects").get(0).get("facts");
        assertThat(facts.size()).as(uri).isEqualTo(1);
        assertThat(commandIds(facts.get(0))).as(uri).containsExactly(subject.toString());
      }
    }

    /** 케이스 39i — 필수 블록의 쪽 회차별 남은 사실 수. */
    @Test
    @DisplayName("필수 블록 회차의 활성 사실 수와 그중 회차 사실 삭제가 걸린 수가 실린다")
    void countsRequiredBlockFacts() {
      FactFixtures.insertActiveFacts(
          guideGen(),
          ANIME_ID,
          7,
          GRAPH,
          List.of(
              Fact.of("31:character:levi", characterPayload("31:character:levi", "Captain")),
              Fact.of("31:character:hange", characterPayload("31:character:hange", "Scientist"))));
      FactFixtures.enqueue(
          guideGen(),
          FactFixtures.targetKey(ANIME_ID, 7, GRAPH),
          "{\"fold_key\": \"31:character:levi\", \"episode_ordinal\": 7, \"remove\": true}",
          "admin-example");

      JsonNode body = json(facts("/v1/anime/{animeId}/facts?subject=31:character:levi"));

      JsonNode count = body.get("requiredBlockFacts").get("7:character-graph");
      assertThat(count.get("active").longValue()).isEqualTo(2);
      assertThat(count.get("pendingRemoval").longValue()).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("사용처·필드 규칙·다시 만들어질 뷰")
  class Surfaces {

    /** 케이스 9 — 카드·압축·시즌 제목·출처 미기록. */
    @Test
    @DisplayName("사용처 요약과 펼친 목록이 카드·압축·시즌 제목·출처 미기록 뷰를 가른다")
    void reportsUsage() {
      seedMergedCharacter();
      FactFixtures.insertActiveFact(
          guideGen(),
          ANIME_ID,
          2,
          "clue-board",
          "31:clue-board:key",
          "{\"clue\": [{\"title\": \"Key\", \"description\": \"basement\"}]}");
      FactFixtures.insertActiveFact(
          guideGen(), ANIME_ID, 1, "season-summary", "31:season-summary:summary", "{}");
      ReviewFixtures.view(ANIME_ID, 5, "en", GRAPH)
          .status("approved")
          .cardTargets(
              """
              [{"view_path": "characters.0", "fold_key": "31:character:eren",
                "fact_path": "characters.0", "episode_ordinal": 2, "editable_fields": ["description"]}]
              """)
          .insert(guideGen());
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          5,
          "en",
          GRAPH,
          "characters.0",
          "31:character:eren",
          "characters.0",
          2,
          """
          [{"fold_key": "31:character:eren", "episode_ordinal": 2, "fact_path": "characters.0",
            "fields": {"description": "Scout"}}]
          """);
      ReviewFixtures.view(ANIME_ID, 5, "en", "clue-board").insert(guideGen());
      ReviewFixtures.insertCardSource(
          guideGen(),
          ANIME_ID,
          5,
          "en",
          "clue-board",
          "clue.0",
          "31:clue-board:key",
          "clue.0",
          2,
          """
          [{"fold_key": "31:clue-board:key", "episode_ordinal": 2, "fact_path": "clue.0",
            "fields": {"title": "Key"}}]
          """);
      ReviewFixtures.view(ANIME_ID, 5, "en", "season-summary")
          .cardTargets(
              """
              [{"view_path": "season.0", "fold_key": "31:season-summary:summary", "fact_path": "",
                "episode_ordinal": 1, "editable_fields": ["summaryTitle"]}]
              """)
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 6, "en", GRAPH)
          .cardTargets(
              """
              [{"view_path": "characters.0", "fold_key": "31:character:eren",
                "fact_path": "characters.0", "episode_ordinal": 2, "editable_fields": []}]
              """)
          .insert(guideGen());

      JsonNode body = json(facts("/v1/anime/{animeId}/facts"));
      JsonNode erenUsage = factOf(body, GRAPH, "31:character:eren", 2).get("usage");
      assertThat(erenUsage.get("viewCount").longValue()).isEqualTo(1);
      assertThat(erenUsage.get("firstBoundary").intValue()).isEqualTo(5);
      assertThat(erenUsage.get("useKinds").toString()).isEqualTo("[\"card\"]");
      assertThat(erenUsage.get("unknownViewCount").longValue()).isEqualTo(1);
      assertThat(
              factOf(body, "clue-board", "31:clue-board:key", 2)
                  .get("usage")
                  .get("useKinds")
                  .toString())
          .isEqualTo("[\"compacted\"]");
      assertThat(
              factOf(body, "season-summary", "31:season-summary:summary", 1)
                  .get("usage")
                  .get("useKinds")
                  .toString())
          .isEqualTo("[\"season_title\"]");

      JsonNode usage =
          json(
              get(
                  "/v1/anime/31/facts/usage?episode=2&block=character-graph&foldKey=31:character:eren"));
      assertThat(usage.get("items").size()).isEqualTo(1);
      JsonNode view = usage.get("items").get(0);
      assertThat(view.get("viewKey").stringValue()).isEqualTo("31:5:en:character-graph");
      assertThat(view.get("status").stringValue()).isEqualTo("approved");
      assertThat(view.get("factPaths").toString()).isEqualTo("[\"characters.0\"]");
      assertThat(usage.get("unknownViews").get(0).get("viewKey").stringValue())
          .isEqualTo("31:6:en:character-graph");
      assertThat(get("/v1/anime/31/facts/usage?episode=2&block=character-graph"))
          .hasStatus(400)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("invalid-query");
    }

    /** 케이스 12 — 마이그레이션이 적재한 규칙이 블록 순서·정렬 순으로 나온다. */
    @Test
    @DisplayName("필드 규칙이 블록 순서·정렬 순으로 나오고 관계 종류는 닫힌 값 8개다")
    void listsFieldRules() {
      JsonNode body = json(get("/v1/fact-field-rules"));

      List<String> blocks = new ArrayList<>();
      body.get("blocks").forEach(block -> blocks.add(block.get("blockType").stringValue()));
      assertThat(blocks.getFirst()).isEqualTo("episode-summary");
      assertThat(blocks).doesNotContain("season-summary").contains(GRAPH, "ability-table");
      JsonNode graph = body.get("blocks").get(blocks.indexOf(GRAPH)).get("fields");
      JsonNode typeTag = null;
      for (JsonNode field : graph) {
        if ("typeTag".equals(field.get("field").stringValue())) {
          typeTag = field;
        }
      }
      assertThat(typeTag).isNotNull();
      assertThat(typeTag.get("valueKind").stringValue()).isEqualTo("closed_many");
      assertThat(typeTag.get("allowedValues").size()).isEqualTo(8);
      assertThat(typeTag.get("allowedValues").get(0).get("labelKo").stringValue()).isEqualTo("가족");
      assertThat(graph.get(0).get("field").stringValue()).as("정렬 순서 1이 먼저").isEqualTo("characters");
    }

    /** 케이스 13 — 상태 넷의 합이 전체이고 사람 수정본은 겹쳐 센다. */
    @Test
    @DisplayName("다시 만들어질 뷰 수가 상태별로 합이 전체가 되고 사람 수정본은 겹쳐 센다")
    void countsRebuildPending() {
      ReviewFixtures.view(ANIME_ID, 1, "en", GRAPH)
          .status("approved")
          .adminEdited()
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 2, "en", GRAPH).status("published").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", GRAPH).status("hidden").insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 4, "en", GRAPH).insert(guideGen());
      for (int boundary = 1; boundary <= 5; boundary++) {
        FactFixtures.insertRebuildPending(guideGen(), ANIME_ID, boundary, "en", GRAPH);
      }

      JsonNode body = json(get("/v1/anime/31/rebuild-pending"));

      assertThat(body.get("total").longValue()).isEqualTo(5);
      assertThat(body.get("approved").longValue()).isEqualTo(1);
      assertThat(body.get("published").longValue()).isEqualTo(1);
      assertThat(body.get("hidden").longValue()).isEqualTo(1);
      assertThat(body.get("other").longValue()).as("초안 1 + 뷰가 사라진 기록 1").isEqualTo(2);
      assertThat(body.get("adminEdited").longValue()).isEqualTo(1);
      assertThat(body.get("latestRecordedAt").stringValue()).isEqualTo("2026-10-20T03:00:00Z");
      JsonNode empty = json(get("/v1/anime/999999/rebuild-pending"));
      assertThat(empty.get("total").longValue()).isZero();
      assertThat(empty.get("latestRecordedAt").isNull()).isTrue();
    }
  }

  /** 사실이 없으면 출처 미기록 뷰도 싣지 않는다 — 있는 사실이면 쓰인 곳이 없어도 싣는다. */
  @Test
  @DisplayName("없는 사실의 사용처는 출처 미기록 뷰까지 비고, 있는 사실은 쓰인 곳이 없어도 출처 미기록 뷰가 실린다")
  void usageOfAMissingFactIsEmpty() {
    seedMergedCharacter();
    ReviewFixtures.view(ANIME_ID, 6, "en", GRAPH)
        .cardTargets(
            """
            [{"view_path": "characters.0", "fold_key": "31:character:armin",
              "fact_path": "characters.0", "episode_ordinal": 3, "editable_fields": []}]
            """)
        .insert(guideGen());

    JsonNode missing =
        json(
            get(
                "/v1/anime/31/facts/usage?episode=3&block=character-graph&foldKey=31:character:nobody"));
    JsonNode present =
        json(
            get(
                "/v1/anime/31/facts/usage?episode=3&block=character-graph&foldKey=31:character:armin"));

    assertThat(missing.get("items").size()).isZero();
    assertThat(missing.get("unknownViews").size()).isZero();
    assertThat(present.get("items").size()).isZero();
    assertThat(present.get("unknownViews").get(0).get("viewKey").stringValue())
        .isEqualTo("31:6:en:character-graph");
  }

  /** 1화 원래 키(대표로 병합됨)·2화 대표 키·3화 다른 인물 — 이름표 셋. */
  private void seedMergedCharacter() {
    FactFixtures.insertEntity(guideGen(), ANIME_ID, "31:character:eren", "character");
    FactFixtures.insertEntity(guideGen(), ANIME_ID, "31:character:eren-old", "character");
    FactFixtures.insertEntity(guideGen(), ANIME_ID, "31:character:armin", "character");
    FactFixtures.insertEntity(guideGen(), ANIME_ID, "31:character:mikasa", "character");
    FactFixtures.merge(guideGen(), "31:character:eren-old", "31:character:eren");
    FactFixtures.insertGlossary(guideGen(), ANIME_ID, "31:character:eren", "Eren Yeager", "에렌");
    FactFixtures.insertGlossary(guideGen(), ANIME_ID, "31:character:eren-old", "Eren Y.", null);
    FactFixtures.insertGlossary(guideGen(), ANIME_ID, "31:character:mikasa", "Mikasa", "미카사");
    FactFixtures.insertActiveFact(
        guideGen(),
        ANIME_ID,
        1,
        GRAPH,
        "31:character:eren-old",
        characterPayload("31:character:eren-old", "Scout"));
    FactFixtures.insertActiveFact(
        guideGen(),
        ANIME_ID,
        2,
        GRAPH,
        "31:character:eren",
        characterPayload("31:character:eren", "Scout"));
    FactFixtures.insertActiveFact(
        guideGen(),
        ANIME_ID,
        3,
        GRAPH,
        "31:character:armin",
        characterPayload("31:character:armin", "Strategist"));
  }

  private static String characterPayload(String entityId, String description) {
    return """
        {"characters": [{"entityId": "%s", "description": "%s",
          "relations": [{"characterEntityId": "31:character:mikasa", "typeTag": ["friend"],
                         "lineTag": "Affinity", "description": "childhood friend"}]}]}
        """
        .formatted(entityId, description);
  }

  private static String timelineKey(int episode, int index) {
    return "31:timeline:e%d-%02d".formatted(episode, index);
  }

  private static String timelinePayload(int episode, int index) {
    return "{\"timeline\": [{\"title\": \"Event %d-%d\", \"description\": \"d\"}]}"
        .formatted(episode, index);
  }

  private static List<String> subjectKeys(JsonNode body) {
    List<String> keys = new ArrayList<>();
    body.get("subjects").forEach(subject -> keys.add(subject.get("subjectKey").stringValue()));
    return keys;
  }

  private static Set<String> commandIds(JsonNode fact) {
    Set<String> ids = new LinkedHashSet<>();
    fact.get("pendingCommands").forEach(command -> ids.add(command.get("commandId").stringValue()));
    return ids;
  }

  private static JsonNode pendingOf(JsonNode fact, UUID commandId) {
    for (JsonNode command : fact.get("pendingCommands")) {
      if (command.get("commandId").stringValue().equals(commandId.toString())) {
        return command;
      }
    }
    throw new AssertionError("command %s is not attached".formatted(commandId));
  }

  private static JsonNode factOf(JsonNode body, String block, String foldKey, int episode) {
    for (JsonNode subject : body.get("subjects")) {
      if (!subject.get("block").stringValue().equals(block)) {
        continue;
      }
      for (JsonNode fact : subject.get("facts")) {
        if (fact.get("foldKey").stringValue().equals(foldKey)
            && fact.get("episode").intValue() == episode) {
          return fact;
        }
      }
    }
    throw new AssertionError("fact %s %s %d is not listed".formatted(block, foldKey, episode));
  }

  private MvcTestResult facts(String uriTemplate) {
    return mvc.get().uri(uriTemplate, ANIME_ID).session(session()).exchange();
  }

  private MvcTestResult get(String uri) {
    return mvc.get().uri(uri).session(session()).exchange();
  }

  private JsonNode json(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return objectMapper.readTree(
        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
  }

  private static org.springframework.mock.web.MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
