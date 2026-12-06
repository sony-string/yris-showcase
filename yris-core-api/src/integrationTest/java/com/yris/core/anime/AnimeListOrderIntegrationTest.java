package com.yris.core.anime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.DatabaseCleaner;
import com.yris.core.curation.CurationFixtures;
import com.yris.core.support.DynamoDbTestcontainersConfiguration;
import com.yris.core.support.GuideViewTestData;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 작품 목록 순서와 목록 강조({@code listBadge}) — 순서는 실제 DB의 정렬 규칙을 태워야만 검증된다.
 *
 * <p>테스트 컨테이너 DB의 기본 정렬 규칙은 코드 포인트 순이라 한글끼리는 우연히 가나다순으로 놓인다. 그래서 {@code ko-x-icu}가 실제로 걸렸는지는
 * 숫자·한글·라틴이 섞인 제목과 영어 대소문자가 섞인 제목으로 가른다 — 코드 포인트 순이면 라틴 대문자가 한글보다, 대문자가 소문자보다 앞에 온다.
 *
 * <p>가이드 열람 판정은 가이드 통합 테스트와 같은 방식으로 만든다 — 게시본 저장소에 작품 메타 아이템(게시 상한)을 심고 그 상한 안에 공개 회차를 둔다. 메타 아이템이
 * 없는 작품은 「준비 중」(false)이다.
 */
@AnimeIntegrationTest
class AnimeListOrderIntegrationTest {

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DynamoDbAsyncClient dynamoDb;

  private CurationFixtures fixtures;
  private GuideViewTestData views;

  /** 목록은 게시 작품 전량을 돌려준다 — 다른 클래스가 남긴 작품·게시본이 섞이면 순서 단언이 무너진다. */
  @BeforeEach
  void startEmpty() {
    databaseCleaner.clear();
    fixtures = new CurationFixtures(jdbcTemplate);
    views = new GuideViewTestData(dynamoDb, DynamoDbTestcontainersConfiguration.GUIDE_TABLE);
    views.clean();
  }

  @AfterEach
  void tearDown() {
    databaseCleaner.clear();
    views.clean();
  }

  @Test
  @DisplayName("한글 제목은 등록 순서와 무관하게 가나다순이다")
  void hangulTitlesAreInGanadaOrder() {
    long haikyu = preparing("하이큐!!", "Haikyu!!");
    long kamen = preparing("가면라이더", "Kamen Rider");
    long dorohedoro = preparing("도로헤도로", "Dorohedoro");
    long naruto = preparing("나루토", "Naruto");

    assertThat(animeIds("ko", null)).containsExactly(kamen, naruto, dorohedoro, haikyu);
  }

  @Test
  @DisplayName("숫자·한글·라틴이 섞이면 숫자 → 한글 → 라틴 순이고, 라틴은 대소문자를 가리지 않는다")
  void mixedScriptTitlesFollowKoreanCollation() {
    long bleach = preparing("BLEACH", "Bleach");
    long reZero = preparing("Re:제로부터 시작하는 이세계 생활", "Re:Zero");
    long eightySix = preparing("86 에이티식스", "86");
    long naruto = preparing("나루토", "Naruto");
    long dandadan = preparing("dandadan", "Dandadan");

    assertThat(animeIds("ko", null)).containsExactly(eightySix, naruto, bleach, dandadan, reZero);
  }

  @Test
  @DisplayName("검색어가 없으면 강조 → 볼 수 있는 가이드 → 준비 중 묶음 순이고, 강조는 NEW·UPDATE를 섞어 가나다순이다")
  void listingGroupsHighlightedThenViewableThenPreparing() {
    long naruto = viewable("나루토", "Naruto");
    long dorohedoro = preparing("도로헤도로", "Dorohedoro");
    long haikyu = viewable("하이큐!!", "Haikyu!!");
    long bleach = viewable("BLEACH", "Bleach");
    long tatami = preparing("다다미", "Tatami");
    long kamen = viewable("가면라이더", "Kamen Rider");
    badge(haikyu, "new");
    badge(kamen, "update");

    JsonNode items = items("ko", null);

    assertThat(idsOf(items)).containsExactly(kamen, haikyu, naruto, bleach, tatami, dorohedoro);
    assertThat(cardOf(items, kamen).get("listBadge").asText()).isEqualTo("update");
    assertThat(cardOf(items, haikyu).get("listBadge").asText()).isEqualTo("new");
    assertThat(cardOf(items, naruto).get("listBadge").isNull()).isTrue();
    assertThat(cardOf(items, tatami).get("listBadge").isNull()).isTrue();
  }

  @Test
  @DisplayName("준비 중 작품은 강조가 켜져 있어도 준비 중 묶음 안에서 가나다순이고 listBadge는 null이다")
  void preparingAnimeIgnoresItsBadge() {
    long haikyu = preparing("하이큐!!", "Haikyu!!");
    long kamen = preparing("가면라이더", "Kamen Rider");
    long naruto = preparing("나루토", "Naruto");
    long tatami = viewable("다다미", "Tatami");
    badge(haikyu, "new");
    badge(naruto, "update");

    JsonNode items = items("ko", null);

    assertThat(idsOf(items)).containsExactly(tatami, kamen, naruto, haikyu);
    assertThat(cardOf(items, haikyu).get("hasViewableGuide").asBoolean()).isFalse();
    assertThat(cardOf(items, haikyu).get("listBadge").isNull()).isTrue();
    assertThat(cardOf(items, naruto).get("listBadge").isNull()).isTrue();
  }

  @Test
  @DisplayName("구두점만 든 검색어는 목록과 같다 — 강조 묶음이 앞에 선다")
  void punctuationOnlyQueryKeepsListingGroups() {
    long naruto = viewable("나루토", "Naruto");
    long haikyu = viewable("하이큐!!", "Haikyu!!");
    badge(haikyu, "new");

    assertThat(animeIds("ko", "!!!")).containsExactly(haikyu, naruto);
  }

  /**
   * "거인": 「거인의 별」은 전방 일치(1), 「가는 거인」·「진격의 거인」·「나의 거인」은 부분 일치(2), 「거인」은 완전 일치(0)다. 볼 수 있는 쪽 안에서는 등급이
   * 제목을 이기고, 완전 일치여도 준비 중이면 뒤로 간다. 강조가 켜진 「진격의 거인」은 앞으로 나오지 않지만 배지는 그대로 싣는다.
   */
  @Test
  @DisplayName("검색은 볼 수 있는 가이드 → 준비 중 묶음이고 묶음 안은 등급 → 가나다순이며 강조를 정렬에 쓰지 않는다")
  void searchOrdersByGradeThenTitleIgnoringBadge() {
    long attack = viewable("진격의 거인", "Attack on Titan");
    long star = viewable("거인의 별", "Star of the Giants");
    long walking = viewable("가는 거인", "Walking Titan");
    long exact = preparing("거인", "Titan");
    long mine = preparing("나의 거인", "My Titan");
    badge(attack, "new");
    badge(mine, "update");

    JsonNode items = items("ko", "거인");

    assertThat(idsOf(items)).containsExactly(star, walking, attack, exact, mine);
    assertThat(cardOf(items, attack).get("listBadge").asText()).isEqualTo("new");
    assertThat(cardOf(items, mine).get("listBadge").isNull()).isTrue();
  }

  @Test
  @DisplayName("lang=en이면 영어 제목 순이다 — 한국어 제목 순과 다르고 대소문자를 가리지 않는다")
  void englishListingFollowsEnglishTitles() {
    long frieren = preparing("장송의 프리렌", "Frieren");
    long attack = preparing("진격의 거인", "Attack on Titan");
    long demonSlayer = preparing("귀멸의 칼날", "Demon Slayer");
    long bocchi = preparing("봇치 더 록!", "bocchi the rock!");
    long chainsaw = preparing("체인소 맨", "Chainsaw Man");

    assertThat(animeIds("en", null))
        .containsExactly(attack, bocchi, chainsaw, demonSlayer, frieren);
    assertThat(animeIds("ko", null))
        .containsExactly(demonSlayer, bocchi, frieren, attack, chainsaw);
  }

  @Test
  @DisplayName("표시 제목이 같으면 id 오름차순이다")
  void sameTitleFallsBackToId() {
    long first = preparing("나루토", "Naruto");
    long kamen = preparing("가면라이더", "Kamen Rider");
    long second = preparing("나루토", "Naruto Shippuden");

    assertThat(animeIds("ko", null)).containsExactly(kamen, first, second);
  }

  @ParameterizedTest(name = "list_badge=\"{0}\" → 거절")
  @ValueSource(strings = {"hot", "NEW", "Update", ""})
  @DisplayName("list_badge는 new·update 밖의 값을 DB가 거절한다")
  void listBadgeRejectsValuesOutsideVocabulary(String value) {
    long naruto = preparing("나루토", "Naruto");

    assertThatThrownBy(() -> badge(naruto, value))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("anime_list_badge_domain");
  }

  @Test
  @DisplayName("list_badge는 new·update·NULL을 받는다")
  void listBadgeAcceptsVocabularyAndNull() {
    long naruto = preparing("나루토", "Naruto");

    assertThatCode(
            () -> {
              badge(naruto, "new");
              badge(naruto, "update");
              badge(naruto, null);
            })
        .doesNotThrowAnyException();
  }

  /** 가이드 준비 중 작품 — 게시본 메타 아이템이 없다. */
  private long preparing(String koTitle, String enTitle) {
    return fixtures.insertOpenedAnime(koTitle, enTitle);
  }

  /** 볼 수 있는 가이드가 있는 작품 — 공개 회차 하나와 그 회차까지의 게시 상한을 둔다. */
  private long viewable(String koTitle, String enTitle) {
    long animeId = fixtures.insertOpenedAnime(koTitle, enTitle);
    Long seasonId =
        jdbcTemplate.queryForObject(
            "insert into season (anime_id, season_number) values (?, 1) returning id",
            Long.class,
            animeId);
    jdbcTemplate.update(
        "insert into episode (season_id, anime_id, episode_number, absolute_number)"
            + " values (?, ?, 1, 1)",
        seasonId,
        animeId);
    views.putMeta(animeId, 1);
    return animeId;
  }

  /** 쓰기 주체가 어드민(크로스 DB 직접 쓰기)이라 테스트도 SQL로 바꾼다. */
  private void badge(long animeId, String value) {
    jdbcTemplate.update("update anime set list_badge = ? where id = ?", value, animeId);
  }

  private JsonNode items(String lang, String q) {
    var request = mvc.get().uri("/v1/anime").param("lang", lang);
    if (q != null) {
      request = request.param("q", q);
    }
    MvcTestResult result = request.exchange();
    assertThat(result).hasStatusOk();
    try {
      return objectMapper
          .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
          .get("items");
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  private List<Long> animeIds(String lang, String q) {
    return idsOf(items(lang, q));
  }

  private static List<Long> idsOf(JsonNode items) {
    return StreamSupport.stream(items.spliterator(), false)
        .map(item -> item.get("animeId").asLong())
        .toList();
  }

  private static JsonNode cardOf(JsonNode items, long animeId) {
    return StreamSupport.stream(items.spliterator(), false)
        .filter(item -> item.get("animeId").asLong() == animeId)
        .findFirst()
        .orElseThrow();
  }
}
