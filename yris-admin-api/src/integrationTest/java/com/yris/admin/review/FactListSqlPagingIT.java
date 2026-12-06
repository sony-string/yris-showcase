package com.yris.admin.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.FactDetailRow;
import com.yris.admin.crossdb.guidegen.repository.DeltaFactViewRepository.SubjectPageRow;
import com.yris.admin.review.FactFixtures.Fact;
import com.yris.admin.review.service.FactSubjectOrderOracle;
import com.yris.admin.review.service.FactSubjectOrderOracle.Position;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 목록의 SQL 쪽 나누기 — 거름·묶기·정렬·쪽 끊기를 SQL로 옮긴 뒤에도 종전 서버 정렬·커서·대기 표시가 그대로인가.
 *
 * <p>정렬을 데이터베이스가 하면 문자열 비교 규칙(로캘)과 블록 순서 산식이 자바와 갈릴 수 있다. 갈리면 배포 전에 받은 커서가 다른 자리에서 이어져 대상이 빠지거나
 * 겹친다. 그래서 같은 고정물에 종전 비교자를 적용한 순서와 쪽을 이어 받은 순서를 견주고, 종전 서버가 낸 커서 문자열을 그대로 보낸다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class FactListSqlPagingIT {

  private static final long ANIME_ID = 41L;
  private static final String GRAPH = "character-graph";
  private static final String TIMELINE = "timeline";

  /** 계약 블록 순서 — 조회에 넘기는 배열과 같은 값이다. */
  private static final String BLOCK_ORDER =
      "{\"episode-summary\",\"character-graph\",\"season-summary\",\"clue-board\",\"timeline\","
          + "\"music-releases\",\"world-memo\",\"battle-record\",\"deduction-board\",\"ability-table\"}";

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired private DeltaFactViewRepository deltaFactViewRepository;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    FactFixtures.clear(guideGen());
  }

  /**
   * 케이스 41 — 위험·첫 회차·블록(어휘 밖 블록 포함)·대표 키가 섞인 대상 70개.
   *
   * <p>어휘 밖 블록은 원천 표의 블록 검사가 막아 평소엔 생기지 않는다. 계약이 블록을 하나 더하는 경우를 흉내 내려고 이 테스트 안에서만 그 검사를 풀었다가 되돌린다.
   * 키에는 대소문자·구두점이 섞인 꼬리를 넣는다 — 로캘 정렬이면 바이트 순과 갈리는 짝이다.
   */
  @Test
  @DisplayName("쪽을 이어 받은 순서가 같은 고정물에 종전 비교자를 적용한 순서와 같다")
  void sqlOrderMatchesTheFormerComparator() {
    String blockCheck =
        guideGen()
            .sql(
                """
                SELECT pg_get_constraintdef(oid) FROM pg_constraint
                 WHERE conname = 'delta_block_ck' AND conrelid = 'delta_version'::regclass
                """)
            .query(String.class)
            .single();
    guideGen().sql("ALTER TABLE delta_version DROP CONSTRAINT delta_block_ck").update();
    try {
      List<Position> expected = seedMixedSubjects();
      expected.sort(FactSubjectOrderOracle.COMPARATOR);

      List<Position> walked = new ArrayList<>();
      String cursor = null;
      int pages = 0;
      do {
        JsonNode page =
            json(
                facts(
                    "/v1/anime/{animeId}/facts?size=7"
                        + (cursor == null ? "" : "&cursor=" + cursor)));
        pages++;
        page.get("subjects").forEach(subject -> walked.add(positionOf(subject)));
        cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").stringValue();
      } while (cursor != null);

      assertThat(pages).isEqualTo(10);
      assertThat(walked).hasSize(70).doesNotHaveDuplicates();
      assertThat(walked).containsExactlyElementsOf(expected);
      assertThat(walked)
          .as("어휘 밖 블록 대상이 실제로 섞였다 — 아니면 위 비교가 그 갈래를 보지 않는다")
          .anySatisfy(position -> assertThat(position.block()).isEqualTo("aa-extra"))
          .anySatisfy(position -> assertThat(position.block()).isEqualTo("zz-extra"));
    } finally {
      FactFixtures.clear(guideGen());
      guideGen()
          .sql("ALTER TABLE delta_version ADD CONSTRAINT delta_block_ck " + blockCheck)
          .update();
    }
  }

  /** 케이스 42 — 종전 서버가 낸 커서 문자열(고정 값)을 그대로 보낸다. */
  @Test
  @DisplayName("종전 형식의 커서로 그 자리 다음 대상부터 빠짐·겹침 없이 이어 받는다")
  void continuesFromAFormerCursor() {
    seedTimeline(2, 10);
    // {"v":1,"r":1,"e":1,"bk":"timeline","k":"41:timeline:e1-04"} — 종전 FactCursor.encode가 낸 값.
    String former =
        "eyJ2IjoxLCJyIjoxLCJlIjoxLCJiayI6InRpbWVsaW5lIiwiayI6IjQxOnRpbWVsaW5lOmUxLTA0In0";

    List<String> keys = new ArrayList<>();
    String cursor = former;
    do {
      JsonNode page = json(facts("/v1/anime/{animeId}/facts?size=4&cursor=" + cursor));
      page.get("subjects").forEach(subject -> keys.add(subject.get("subjectKey").stringValue()));
      cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").stringValue();
    } while (cursor != null);

    List<String> expected = new ArrayList<>();
    for (int index = 5; index < 10; index++) {
      expected.add(timelineKey(1, index));
    }
    for (int index = 0; index < 10; index++) {
      expected.add(timelineKey(2, index));
    }
    assertThat(keys).containsExactlyElementsOf(expected);

    // {"v":1,"r":1,"e":1,"bk":"timeline","k":"41:timeline:e1-045"} — 그사이 사라진 대상의 자리.
    String vanished =
        "eyJ2IjoxLCJyIjoxLCJlIjoxLCJiayI6InRpbWVsaW5lIiwiayI6IjQxOnRpbWVsaW5lOmUxLTA0NSJ9";
    assertThat(subjectKeys(json(facts("/v1/anime/{animeId}/facts?size=1&cursor=" + vanished))))
        .as("커서 자리의 대상이 없어도 그보다 뒤인 첫 대상부터다")
        .containsExactly(timelineKey(1, 5));
  }

  /** 케이스 43 — 합쳐진 옛 저장 키로 걸린 대상 전체 삭제는 그 옛 키 사실이 거름 밖이어도 대표 키 사실에 붙는다. */
  @Test
  @DisplayName("거른 회차 밖 옛 키로 걸린 대상 전체 삭제가 대표 키 사실에 붙고 필수 블록 삭제 수에도 든다")
  void subjectRemovalOnAFilteredOutMergedKeyAttaches() {
    FactFixtures.insertEntity(guideGen(), ANIME_ID, "41:character:eren", "character");
    FactFixtures.insertEntity(guideGen(), ANIME_ID, "41:character:eren-old", "character");
    FactFixtures.merge(guideGen(), "41:character:eren-old", "41:character:eren");
    FactFixtures.insertActiveFact(
        guideGen(), ANIME_ID, 1, GRAPH, "41:character:eren-old", characterPayload("eren-old"));
    FactFixtures.insertActiveFact(
        guideGen(), ANIME_ID, 2, GRAPH, "41:character:eren", characterPayload("eren"));
    UUID subject =
        FactFixtures.enqueue(
            guideGen(),
            FactFixtures.targetKey(ANIME_ID, 9, GRAPH),
            "{\"fold_key\": \"41:character:eren-old\", \"remove\": true}",
            "admin-example");

    JsonNode body = json(facts("/v1/anime/{animeId}/facts?episode=2"));

    assertThat(subjectKeys(body)).containsExactly("41:character:eren");
    JsonNode facts = body.get("subjects").get(0).get("facts");
    assertThat(facts.size()).isEqualTo(1);
    assertThat(facts.get(0).get("pendingCommands").get(0).get("commandId").stringValue())
        .isEqualTo(subject.toString());
    assertThat(facts.get(0).get("pendingCommands").get(0).get("scope").stringValue())
        .isEqualTo("subject");
    JsonNode required = body.get("requiredBlockFacts").get("2:character-graph");
    assertThat(required.get("active").longValue()).isEqualTo(1);
    assertThat(required.get("pendingRemoval").longValue()).isEqualTo(1);
    assertThat(body.get("summary").get("pendingSourceCommandCount").longValue()).isEqualTo(1);
  }

  /** 케이스 44 — 대상 쪽은 쪽 크기 + 1행만, 쪽 상세는 쪽 대상 짝의 행만 돌려준다. */
  @Test
  @DisplayName("대상 쪽은 쪽 크기+1행만 오고, 쪽 상세는 같은 저장 키를 쓰는 다른 블록의 행을 빼고 준다")
  void readsOnlyThePage() {
    seedTimeline(7, 10);
    String shared = timelineKey(1, 0);
    FactFixtures.insertActiveFact(
        guideGen(),
        ANIME_ID,
        1,
        "clue-board",
        shared,
        "{\"clue\": [{\"title\": \"Same key\", \"description\": \"other block\"}]}");

    List<SubjectPageRow> page =
        deltaFactViewRepository.findSubjectPage(
            ANIME_ID, null, null, null, null, BLOCK_ORDER, null, null, null, null, 11);
    assertThat(page).as("작품의 대상 71개 중 쪽 크기 10 + 1").hasSize(11);
    assertThat(page.getFirst().getBlock())
        .as("같은 회차에서 단서판이 타임라인보다 계약 순서가 앞이다")
        .isEqualTo("clue-board");

    List<FactDetailRow> details =
        deltaFactViewRepository.findFactDetails(
            ANIME_ID,
            "{\"" + shared + "\"}",
            "{\"" + TIMELINE + "\"}",
            "{\"" + shared + "\"}",
            null,
            null,
            null);
    assertThat(details)
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getBlock()).isEqualTo(TIMELINE);
              assertThat(row.getFoldKey()).isEqualTo(shared);
            });

    JsonNode body = json(facts("/v1/anime/{animeId}/facts?size=10"));
    assertThat(body.get("subjects").size()).isEqualTo(10);
    assertThat(body.get("nextCursor").isNull()).isFalse();
    for (JsonNode subject : body.get("subjects")) {
      boolean clueSubject = subject.get("block").stringValue().equals("clue-board");
      for (JsonNode fact : subject.get("facts")) {
        assertThat(fact.get("payload").has("clue"))
            .as("사실은 제 블록 대상 밑에만 실린다")
            .isEqualTo(clueSubject);
      }
    }
    JsonNode clue = body.get("subjects").get(0);
    assertThat(clue.get("block").stringValue()).isEqualTo("clue-board");
    assertThat(clue.get("facts").size()).isEqualTo(1);
    assertThat(body.get("subjects").get(1).get("facts").size())
        .as("같은 저장 키의 타임라인 대상에 단서판 사실이 섞이지 않는다")
        .isEqualTo(1);
  }

  /**
   * 대상 70개 — 블록 여섯(어휘 밖 둘), 첫 회차 넷, 위험 셋 갈래, 꼬리가 대소문자·구두점으로 갈리는 키. 셋 중 하나는 두 회차에 걸친다.
   *
   * @return 각 대상의 정렬 자리(순서 없음)
   */
  private List<Position> seedMixedSubjects() {
    List<String> blocks =
        List.of(TIMELINE, "clue-board", "world-memo", GRAPH, "zz-extra", "aa-extra");
    List<String> tails = List.of("B", "a", "_a", "-a", "A", "b", "Z", "z0", "aa", "a-");
    Map<String, List<Fact>> byChain = new LinkedHashMap<>();
    Map<String, List<String>> riskyByChain = new LinkedHashMap<>();
    Map<String, List<String>> incompleteByChain = new LinkedHashMap<>();
    List<Position> positions = new ArrayList<>();
    for (int index = 0; index < 70; index++) {
      String block = blocks.get(index % blocks.size());
      String key = "41:%s:%s%d".formatted(block, tails.get(index % tails.size()), index / 10);
      int first = 1 + (index * 7) % 4;
      String payload = "{\"timeline\": [{\"title\": \"S%d\"}]}".formatted(index);
      int last = index % 3 == 0 ? first + 2 : first;
      chainOf(byChain, first, block).add(Fact.of(key, payload));
      if (last != first) {
        chainOf(byChain, last, block).add(Fact.of(key, payload));
      }
      boolean risky = index % 7 == 0 || index % 11 == 0;
      if (index % 7 == 0) {
        riskyByChain.computeIfAbsent(chain(last, block), ignored -> new ArrayList<>()).add(key);
      }
      if (index % 11 == 0) {
        incompleteByChain
            .computeIfAbsent(chain(first, block), ignored -> new ArrayList<>())
            .add(key);
      }
      positions.add(new Position(risky ? 0 : 1, first, block, key));
    }
    byChain.forEach(
        (chain, facts) -> {
          String[] parts = chain.split("\u0000");
          int episode = Integer.parseInt(parts[0]);
          String block = parts[1];
          String bodyHash =
              FactFixtures.insertActiveFacts(guideGen(), ANIME_ID, episode, block, facts);
          for (String key : riskyByChain.getOrDefault(chain, List.of())) {
            FactFixtures.insertScore(
                guideGen(),
                ANIME_ID,
                FactFixtures.deltaId(ANIME_ID, episode, block, key, bodyHash),
                true,
                false,
                false);
          }
          for (String key : incompleteByChain.getOrDefault(chain, List.of())) {
            if (riskyByChain.getOrDefault(chain, List.of()).contains(key)) {
              continue;
            }
            FactFixtures.insertScore(
                guideGen(),
                ANIME_ID,
                FactFixtures.deltaId(ANIME_ID, episode, block, key, bodyHash),
                false,
                false,
                true);
          }
        });
    return positions;
  }

  private static List<Fact> chainOf(Map<String, List<Fact>> byChain, int episode, String block) {
    return byChain.computeIfAbsent(chain(episode, block), ignored -> new ArrayList<>());
  }

  private static String chain(int episode, String block) {
    return episode + "\u0000" + block;
  }

  /** 회차 1~{@code episodes}마다 타임라인 대상 {@code perEpisode}개 — 위험 없음. */
  private void seedTimeline(int episodes, int perEpisode) {
    for (int episode = 1; episode <= episodes; episode++) {
      List<Fact> facts = new ArrayList<>();
      for (int index = 0; index < perEpisode; index++) {
        facts.add(
            Fact.of(
                timelineKey(episode, index),
                "{\"timeline\": [{\"title\": \"Event %d-%d\", \"description\": \"d\"}]}"
                    .formatted(episode, index)));
      }
      FactFixtures.insertActiveFacts(guideGen(), ANIME_ID, episode, TIMELINE, facts);
    }
  }

  private static String timelineKey(int episode, int index) {
    return "41:timeline:e%d-%02d".formatted(episode, index);
  }

  private static String characterPayload(String slug) {
    return """
        {"characters": [{"entityId": "41:character:%s", "description": "Scout",
          "relations": []}]}
        """
        .formatted(slug);
  }

  private static Position positionOf(JsonNode subject) {
    return new Position(
        subject.get("hasRisk").booleanValue() ? 0 : 1,
        subject.get("firstEpisode").intValue(),
        subject.get("block").stringValue(),
        subject.get("subjectKey").stringValue());
  }

  private static List<String> subjectKeys(JsonNode body) {
    List<String> keys = new ArrayList<>();
    body.get("subjects").forEach(subject -> keys.add(subject.get("subjectKey").stringValue()));
    return keys;
  }

  private MvcTestResult facts(String uriTemplate) {
    return mvc.get()
        .uri(uriTemplate, ANIME_ID)
        .session(
            AdminSessionTestSupport.authenticatedSession(
                AdminSessionTestSupport.ACCOUNT_ID, Instant.now()))
        .exchange();
  }

  private JsonNode json(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return objectMapper.readTree(
        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
