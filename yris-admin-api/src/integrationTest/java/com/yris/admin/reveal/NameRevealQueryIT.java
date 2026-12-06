package com.yris.admin.reveal;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.reveal.NameRevealFixtures.ChangeSeed;
import com.yris.admin.review.FactFixtures;
import com.yris.admin.review.ReviewFixtures;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 공개 회차 목록·묶음 하나를 <strong>실제 계약 뷰 위에서</strong> 돌린다 — 정렬·쪽·종류·검색·묶음 요약·상세 순서·묶음 참조.
 *
 * <p>원천 행은 정책 줄·등재·뷰 판 표에 직접 넣고 응답은 HTTP로 읽는다. 가린 곳 수는 계약 뷰가 판의 가림 기록에서 세므로, 그 수가 필요한 시험은 가림 기록이 있는
 * 판을 함께 넣는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class NameRevealQueryIT {

  private static final long ANIME_ID = 51L;
  private static final long UNREGISTERED_ANIME_ID = 59L;
  private static final String LIST = "/v1/anime/%d/name-reveals".formatted(ANIME_ID);
  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 10, 20, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private MockMvcTester mvc;

  @Autowired private ObjectMapper objectMapper;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    NameRevealFixtures.clear(guideGen());
    ReviewFixtures.clear(guideGen());
    FactFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("목록")
  class GroupList {

    /**
     * 케이스 1 — 가린 곳 3 → 1(셋) → 첫 등장보다 늦음 → 나머지(넷). 같은 순위의 이름은 숫자·한글·라틴 대소문자를 섞어, 한국어 ICU 정렬(숫자 → 한글
     * → 라틴, 대소문자 무시)이 바이트 순·컨테이너 기본 정렬과 다른 답을 내게 했다.
     */
    @Test
    @DisplayName("가린 곳 수 → 늦은 공개 → 나머지, 같은 순위는 한국어 ICU 정렬 → 묶음 키다")
    void ordersByMaskedLateThenKoreanCollation() {
      for (String name : List.of("zeta", "10단", "가야", "Ace", "2호", "가을", "beta", "Zoro")) {
        NameRevealFixtures.policy(ANIME_ID, name).revealStart(1).insert(guideGen());
      }
      FactFixtures.insertEntity(guideGen(), ANIME_ID, "51:character:nami", "character");
      NameRevealFixtures.insertGlossary(guideGen(), ANIME_ID, "51:character:nami", "Nami", "나미", 2);
      NameRevealFixtures.policy(ANIME_ID, "51:character:nami")
          .surfaces("Nami")
          .source("registry")
          .basis("registry")
          .group("51:character:nami", "registry")
          .revealStart(5)
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 1, "en", "episode-summary")
          .masking(4, List.of("zeta", "10단", "가야", "Ace"))
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 2, "en", "episode-summary")
          .masking(1, List.of("zeta"))
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 3, "en", "episode-summary")
          .masking(1, List.of("zeta"))
          .insert(guideGen());

      JsonNode page = body(get(LIST));

      assertThat(texts(page.get("page").get("items"), "groupKey"))
          .containsExactly(
              "zeta", "10단", "가야", "Ace", "51:character:nami", "2호", "가을", "beta", "Zoro");
      assertThat(ints(page.get("page").get("items"), "maskedCount"))
          .containsExactly(3, 1, 1, 1, 0, 0, 0, 0, 0);
      JsonNode late = page.get("page").get("items").get(4);
      assertThat(late.get("laterThanFirst").booleanValue()).isTrue();
      assertThat(late.get("firstAppearance").intValue()).isEqualTo(2);
      assertThat(late.get("nameKo").asString()).isEqualTo("나미");
    }

    /** 케이스 2 — 쪽 크기 20 고정, 범위 밖 쪽도 전체 수를 싣는다. 종류 칸 수는 검색어를 따른다. */
    @Test
    @DisplayName("인물 45·능력 3 — 20·20·5, 4쪽은 빈 목록, 종류 칸 수는 검색어를 따른다")
    void pagesAndCountsByKind() {
      for (int index = 0; index < 45; index++) {
        NameRevealFixtures.policy(ANIME_ID, "Person %02d".formatted(index)).insert(guideGen());
      }
      for (int index = 0; index < 3; index++) {
        String key = "51:ability:skill-%d".formatted(index);
        NameRevealFixtures.policy(ANIME_ID, key)
            .surfaces("Skill %d".formatted(index))
            .source("registry")
            .basis("registry")
            .group(key, "registry")
            .insert(guideGen());
      }

      List<Integer> sizes = new ArrayList<>();
      for (int page = 1; page <= 4; page++) {
        JsonNode body = body(get(LIST + "?page=" + page));
        sizes.add(body.get("page").get("items").size());
        assertThat(body.get("page").get("totalCount").longValue()).isEqualTo(45);
        assertThat(body.get("page").get("page").intValue()).isEqualTo(page);
        assertThat(body.get("page").get("size").intValue()).isEqualTo(20);
        assertThat(body.get("kindCounts").get("person").longValue()).isEqualTo(45);
        assertThat(body.get("kindCounts").get("abilityBattle").longValue()).isEqualTo(3);
      }
      assertThat(sizes).containsExactly(20, 20, 5, 0);

      JsonNode searched = body(get(LIST + "?q={q}", "Person 1"));
      assertThat(searched.get("page").get("totalCount").longValue())
          .as("Person 10~19")
          .isEqualTo(10);
      assertThat(searched.get("kindCounts").get("person").longValue()).isEqualTo(10);
      assertThat(searched.get("kindCounts").get("abilityBattle").longValue()).isZero();
      JsonNode skills = body(get(LIST + "?kind=ability-battle&q={q}", "skill"));
      assertThat(skills.get("page").get("totalCount").longValue()).isEqualTo(3);
      assertThat(skills.get("kindCounts").get("person").longValue()).isZero();
    }

    /** 케이스 3 — 종류 칸은 줄 종류로 거른다. 단서·설정 레지스트리 키는 계약 뷰가 대상에서 뺀다. */
    @Test
    @DisplayName("인물 칸은 인물만, 능력·전투 칸은 능력·전투만, 단서·설정은 어느 칸에도 없다")
    void filtersByKind() {
      NameRevealFixtures.policy(ANIME_ID, "Luffy").insert(guideGen());
      registry("51:ability:gomu", "Gomu Gomu");
      registry("51:battle:enies-lobby", "Enies Lobby Raid");
      registry("51:clue:poneglyph", "Poneglyph");
      registry("51:setting:grand-line", "Grand Line");

      assertThat(texts(body(get(LIST)).get("page").get("items"), "groupKey"))
          .containsExactly("Luffy");
      JsonNode abilities = body(get(LIST + "?kind=ability-battle"));
      assertThat(texts(abilities.get("page").get("items"), "groupKey"))
          .containsExactlyInAnyOrder("51:ability:gomu", "51:battle:enies-lobby");
      assertThat(texts(abilities.get("page").get("items"), "kind"))
          .containsExactlyInAnyOrder("ability", "battle");
    }

    /** 케이스 4 — 표기·한국어 표기 중 하나라도 대소문자 무시로 포함하면 남는다. {@code %}는 글자 그대로다. */
    @Test
    @DisplayName("조로·ZORO·50% — 표기 하나라도 맞으면 남고, 대소문자를 무시하며, %는 글자 그대로 맞춘다")
    void searchesSurfaces() {
      NameRevealFixtures.policy(ANIME_ID, "Roronoa Zoro")
          .surfaces("Roronoa Zoro", "조로")
          .insert(guideGen());
      NameRevealFixtures.policy(ANIME_ID, "Nami").insert(guideGen());
      NameRevealFixtures.policy(ANIME_ID, "50% man").insert(guideGen());
      NameRevealFixtures.policy(ANIME_ID, "500 man").insert(guideGen());
      FactFixtures.insertEntity(guideGen(), ANIME_ID, "51:character:sanji", "character");
      NameRevealFixtures.insertGlossary(
          guideGen(), ANIME_ID, "51:character:sanji", "Sanji", "상디", null);
      registry("51:character:sanji", "Sanji");

      assertThat(groupKeysFor("조로")).containsExactly("Roronoa Zoro");
      assertThat(groupKeysFor("ZORO")).containsExactly("Roronoa Zoro");
      assertThat(groupKeysFor("50%")).containsExactly("50% man");
      assertThat(groupKeysFor("상디")).as("한국어 표기로도 찾는다").containsExactly("51:character:sanji");
      assertThat(groupKeysFor("  ")).as("공백만이면 거름 없음").hasSize(5);
    }

    /** 케이스 5 — 조회 형식 위반은 전부 invalid-query다. */
    @Test
    @DisplayName("kind=x·page=0·q 101자·해독 안 되는 묶음 참조는 400 invalid-query다")
    void rejectsMalformedQueries() {
      for (String uri :
          List.of(
              LIST + "?kind=x",
              LIST + "?page=0",
              LIST + "?page=abc",
              LIST + "?q=" + "가".repeat(101),
              LIST + "/" + "!!!",
              LIST + "/" + NameRevealFixtures.ref("A") + "==")) {
        assertThat(get(uri))
            .as(uri)
            .hasStatus(400)
            .bodyJson()
            .extractingPath("$.type")
            .isEqualTo("invalid-query");
      }
      assertThat(get(LIST + "?q=" + "가".repeat(100))).hasStatusOk();
    }

    /** 케이스 6 — 없는 작품은 오류가 아니라 빈 쪽이다(사실 목록 선례). */
    @Test
    @DisplayName("등록되지 않은 작품은 200 빈 쪽이다")
    void unknownAnimeIsEmptyPage() {
      JsonNode page = body(get("/v1/anime/%d/name-reveals".formatted(UNREGISTERED_ANIME_ID)));

      assertThat(page.get("page").get("items").size()).isZero();
      assertThat(page.get("page").get("totalCount").longValue()).isZero();
      assertThat(page.get("kindCounts").get("person").longValue()).isZero();
      assertThat(page.get("kindCounts").get("abilityBattle").longValue()).isZero();
    }

    /**
     * 케이스 7 — 레지스트리·로스터·별칭 셋이 한 묶음. 공개 회차는 상세 순서 첫 줄(레지스트리)의 값이고 균일하지 않다. 가린 곳 수는 줄 합(나미 표기를 레지스트리
     * 줄과 로스터 줄이 나눠 가져 두 번 센다)이 아니라 묶음 안 서로 다른 (판, 표기) 쌍이다.
     */
    @Test
    @DisplayName("묶음 요약 — 이름·표기 수·가린 곳 수·대표 공개 회차·고정·다시 확인 안내·사람 기록")
    void summarizesGroup() {
      seedNamiGroup();
      ReviewFixtures.view(ANIME_ID, 1, "en", "episode-summary")
          .masking(2, List.of("Nami", "Nami-swan"))
          .insert(guideGen());
      ReviewFixtures.view(ANIME_ID, 1, "ko", "episode-summary")
          .masking(1, List.of("나미"))
          .insert(guideGen());

      JsonNode group = body(get(LIST)).get("page").get("items").get(0);

      assertThat(group.get("groupRef").asString())
          .isEqualTo(NameRevealFixtures.ref("51:character:nami"));
      assertThat(group.get("kind").asString()).isEqualTo("person");
      assertThat(group.get("nameKo").asString()).isEqualTo("나미");
      assertThat(group.get("nameEn").asString()).isEqualTo("Nami");
      assertThat(group.get("surfaceCount").intValue()).as("Nami·나미·Nami-swan").isEqualTo(3);
      assertThat(group.get("maskedCount").intValue())
          .as("(en, Nami)·(en, Nami-swan)·(ko, 나미) — 줄 합이면 5")
          .isEqualTo(3);
      assertThat(group.get("revealStart").intValue()).isEqualTo(5);
      assertThat(group.get("revealUniform").booleanValue()).isFalse();
      assertThat(group.get("pinned").booleanValue()).isTrue();
      assertThat(group.get("recheck").booleanValue()).isTrue();
      assertThat(group.get("recheckNote").get("surfaces").get(0).asString()).isEqualTo("Nami-chan");
      assertThat(group.get("recheckNote").get("releasedRevealStart").intValue()).isEqualTo(1);
      assertThat(group.get("lastHumanActor").asString()).isEqualTo("admin-late");
      assertThat(group.get("lastHumanAt").asString()).isEqualTo("2026-10-20T02:00:00Z");
      assertThat(group.get("maskPending").booleanValue()).isFalse();
    }

    /** 케이스 8 — 묶음 키가 비어 있는 옛 줄은 이름 키가 곧 묶음 키다. */
    @Test
    @DisplayName("묶음 키 없는 옛 줄은 줄마다 한 묶음이다")
    void legacyRowsAreTheirOwnGroups() {
      NameRevealFixtures.policy(ANIME_ID, "Usopp").insert(guideGen());
      NameRevealFixtures.policy(ANIME_ID, "Sogeking").insert(guideGen());

      JsonNode items = body(get(LIST)).get("page").get("items");

      assertThat(texts(items, "groupKey")).containsExactly("Sogeking", "Usopp");
      assertThat(texts(items, "groupRef"))
          .containsExactly(NameRevealFixtures.ref("Sogeking"), NameRevealFixtures.ref("Usopp"));
    }
  }

  @Nested
  @DisplayName("묶음 하나")
  class GroupDetail {

    /** 케이스 10 — 줄 순서는 역할(레지스트리 → 로스터 → 별칭 → 자막 → 수기) → 이름 키 바이트 순. */
    @Test
    @DisplayName("역할 순·같은 역할은 이름 키 바이트 순, 줄마다 각 열과 회차 고르기 상한")
    void returnsRowsInRoleOrder() {
      seedNamiGroup();
      NameRevealFixtures.policy(ANIME_ID, "manual:nami")
          .surfaces("Cat Burglar")
          .source("manual")
          .basis("manual")
          .group("51:character:nami", "manual")
          .revealStart(9)
          .insert(guideGen());
      NameRevealFixtures.policy(ANIME_ID, "Nami (sub)")
          .surfaces("Nami (sub)")
          .group("51:character:nami", "subtitle")
          .revealStart(2)
          .insert(guideGen());
      NameRevealFixtures.policy(ANIME_ID, "Alias:A")
          .surfaces("Nami A")
          .group("51:character:nami", "alias")
          .revealStart(4)
          .insert(guideGen());
      for (int boundary = 1; boundary <= 4; boundary++) {
        ReviewFixtures.view(ANIME_ID, boundary, "en", "episode-summary").insert(guideGen());
      }
      ReviewFixtures.view(ANIME_ID, 1, "ko", "episode-summary").insert(guideGen());

      JsonNode group = body(get(LIST + "/" + NameRevealFixtures.ref("51:character:nami")));

      assertThat(group.get("groupKey").asString()).isEqualTo("51:character:nami");
      assertThat(group.get("kind").asString()).isEqualTo("person");
      assertThat(group.get("nameKo").asString()).isEqualTo("나미");
      assertThat(group.get("nameEn").asString()).isEqualTo("Nami");
      assertThat(group.get("firstAppearance").intValue()).isEqualTo(1);
      assertThat(group.get("lastBoundary").intValue()).isEqualTo(4);
      assertThat(texts(group.get("rows"), "nameKey"))
          .as("별칭 둘은 바이트 순 — 대문자 A가 소문자 a보다 앞")
          .containsExactly(
              "51:character:nami",
              "roster:nami",
              "Alias:A",
              "alias:nami-swan",
              "Nami (sub)",
              "manual:nami");
      assertThat(texts(group.get("rows"), "role"))
          .containsExactly("registry", "roster", "alias", "alias", "subtitle", "manual");
      JsonNode registry = group.get("rows").get(0);
      assertThat(registry.get("kind").asString()).isEqualTo("person");
      assertThat(registry.get("source").asString()).isEqualTo("registry");
      assertThat(registry.get("displayKo").asString()).isEqualTo("나미");
      assertThat(registry.get("revealStart").intValue()).isEqualTo(5);
      assertThat(registry.get("basis").asString()).isEqualTo("registry");
      assertThat(registry.get("pinned").booleanValue()).isFalse();
      JsonNode alias = group.get("rows").get(3);
      assertThat(texts(alias.get("surfaces"))).containsExactly("Nami-swan");
      assertThat(alias.get("pinned").booleanValue()).isTrue();
      assertThat(alias.get("basis").asString()).isEqualTo("manual");
      assertThat(alias.get("lastHumanActor").asString()).isEqualTo("admin-late");
      assertThat(alias.get("recheck").booleanValue()).isFalse();
      JsonNode roster = group.get("rows").get(1);
      assertThat(roster.get("recheck").booleanValue()).isTrue();
      assertThat(texts(roster.get("recheckSurfaces"))).containsExactly("Nami-chan");
      assertThat(roster.get("recheckReleasedRevealStart").intValue()).isEqualTo(1);
      assertThat(roster.get("displayKo").isNull()).isTrue();
      assertThat(roster.get("maskedCount").intValue()).isZero();
      assertThat(roster.get("maskPending").booleanValue()).isFalse();
    }

    /** 케이스 11 — 풀리는 참조인데 줄이 없다. */
    @Test
    @DisplayName("줄이 없는 묶음은 404 not-found다")
    void missingGroupIsNotFound() {
      assertThat(get(LIST + "/" + NameRevealFixtures.ref("Nobody")))
          .hasStatus(404)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("not-found");
    }

    /** 케이스 12 — 키에 경로·인코딩 특수문자가 들어도 목록의 참조로 상세·저장이 왕복한다. */
    @Test
    @DisplayName("키에 /·%·공백·한글·:이 들어도 목록의 groupRef로 상세·저장이 왕복한다")
    void groupRefRoundTrips() {
      String key = "Mr. 2/Bon %20 클레이:x";
      NameRevealFixtures.policy(ANIME_ID, key).revealStart(3).insert(guideGen());

      String ref = body(get(LIST)).get("page").get("items").get(0).get("groupRef").asString();
      JsonNode group = body(get(LIST + "/" + ref));
      MvcTestResult saved =
          mvc.put()
              .uri(LIST + "/" + ref)
              .session(session())
              .contentType(MediaType.APPLICATION_JSON)
              .content(
                  """
                  {"rows": [{"nameKey": %s, "seenRevealStart": 3, "seenBasis": "subtitle",
                             "change": true, "revealStart": 4}], "reason": "왕복"}
                  """
                      .formatted(objectMapper.writeValueAsString(key)))
              .exchange();

      assertThat(ref).isEqualTo(NameRevealFixtures.ref(key));
      assertThat(group.get("groupKey").asString()).isEqualTo(key);
      assertThat(group.get("groupRef").asString()).isEqualTo(ref);
      assertThat(saved).hasStatusOk();
      assertThat(body(get(LIST + "/" + ref)).get("rows").get(0).get("revealStart").intValue())
          .isEqualTo(4);
    }
  }

  /**
   * 레지스트리 1(5화, 첫 등장 1화)·로스터 1(5화, 고정 풀림 다시 확인)·별칭 1(3화 고정, 사람 기록 둘) — 값이 다른 세 줄 묶음.
   *
   * <p>사람 기록은 로스터 줄에 이른 저장, 별칭 줄에 늦은 저장이 있다. 가장 늦은 기록의 행위자가 묶음의 행위자다.
   */
  private void seedNamiGroup() {
    FactFixtures.insertEntity(guideGen(), ANIME_ID, "51:character:nami", "character");
    NameRevealFixtures.insertGlossary(guideGen(), ANIME_ID, "51:character:nami", "Nami", "나미", 1);
    NameRevealFixtures.policy(ANIME_ID, "51:character:nami")
        .surfaces("Nami")
        .source("registry")
        .basis("registry")
        .group("51:character:nami", "registry")
        .revealStart(5)
        .insert(guideGen());
    NameRevealFixtures.policy(ANIME_ID, "roster:nami")
        .surfaces("나미", "Nami")
        .source("roster")
        .basis("link")
        .group("51:character:nami", "roster")
        .revealStart(5)
        .insert(guideGen());
    NameRevealFixtures.policy(ANIME_ID, "alias:nami-swan")
        .surfaces("Nami-swan")
        .basis("manual")
        .group("51:character:nami", "alias")
        .revealStart(3)
        .insert(guideGen());
    NameRevealFixtures.insertChange(
        guideGen(),
        ChangeSeed.save(
            ANIME_ID, "roster:nami", "51:character:nami", 1, 1, "admin-early", BASE_TIME));
    NameRevealFixtures.insertChange(
        guideGen(),
        ChangeSeed.pinReleased(
            ANIME_ID,
            "roster:nami",
            "51:character:nami",
            1,
            5,
            List.of("Nami-chan"),
            UUID.randomUUID().toString(),
            BASE_TIME.plusHours(1)));
    NameRevealFixtures.insertChange(
        guideGen(),
        ChangeSeed.save(
            ANIME_ID,
            "alias:nami-swan",
            "51:character:nami",
            5,
            3,
            "admin-late",
            BASE_TIME.plusHours(2)));
  }

  private void registry(String key, String surface) {
    NameRevealFixtures.policy(ANIME_ID, key)
        .surfaces(surface)
        .source("registry")
        .basis("registry")
        .group(key, "registry")
        .insert(guideGen());
  }

  private List<String> groupKeysFor(String q) {
    return texts(body(get(LIST + "?q={q}", q)).get("page").get("items"), "groupKey");
  }

  /** 검색어처럼 인코딩이 걸리는 값은 템플릿 변수로 넘긴다 — 문자열에 넣으면 {@code %}가 두 번 인코딩된다. */
  private MvcTestResult get(String uriTemplate, Object... uriVariables) {
    return mvc.get().uri(uriTemplate, uriVariables).session(session()).exchange();
  }

  private JsonNode body(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    return objectMapper.readTree(
        new String(result.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8));
  }

  private static List<String> texts(JsonNode array, String field) {
    List<String> values = new ArrayList<>();
    array.forEach(node -> values.add(node.get(field).asString()));
    return values;
  }

  private static List<String> texts(JsonNode array) {
    List<String> values = new ArrayList<>();
    array.forEach(node -> values.add(node.asString()));
    return values;
  }

  private static List<Integer> ints(JsonNode array, String field) {
    List<Integer> values = new ArrayList<>();
    array.forEach(node -> values.add(node.get(field).intValue()));
    return values;
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
