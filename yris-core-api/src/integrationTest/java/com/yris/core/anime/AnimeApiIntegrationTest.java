package com.yris.core.anime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.DatabaseCleaner;
import com.yris.core.curation.CurationFixtures;
import com.yris.core.curation.CurationFixtures.AnimeRow;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * SPEC-FDH-27-list §4 수용 케이스의 BE 통합분 — 매칭·정렬·정규화·제약은 실제 DB 함수를 태워야만 검증된다. 케이스 번호는 SPEC 표({@code
 * yris-docs/story/FDH-27/FDH-110/spec.md})를 따른다.
 *
 * <p><strong>SPEC과 실스키마의 어긋남 한 곳</strong>: SPEC 픽스처는 제목 3축(ko/en/jp)을 전제하나 {@code translation}에는
 * {@code jp_text}가 없다(V1 curation 스키마 실측). 원제(jp) 검색 케이스는 {@code anime_alias}(lang {@code ja})로
 * 흡수했다 — SPEC 개정 대상으로 보고돼 있다.
 */
@AnimeIntegrationTest
class AnimeApiIntegrationTest {

  private static final String COVER_A = "covers/a.jpg";

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;
  @Autowired private ObjectMapper objectMapper;

  private CurationFixtures fixtures;
  private long animeA;
  private long animeB;
  private long animeC;
  private long animeD;
  private long translationA;

  @BeforeEach
  void seedFixtures() {
    fixtures = new CurationFixtures(jdbcTemplate);
    translationA = fixtures.insertTranslation("강철의 연금술사", "Fullmetal Alchemist");
    animeA =
        fixtures.insertAnime(
            AnimeRow.opened(translationA)
                .withCoverAssetKey(COVER_A)
                .withOptionalFields("action", 64));
    animeB =
        fixtures.insertAnime(
            AnimeRow.opened(fixtures.insertTranslation("진격의 거인", "Attack on Titan"))
                .withCoverAssetKey("covers/b.jpg")
                .withOptionalFields("action", 87));
    animeC =
        fixtures.insertAnime(
            AnimeRow.opened(
                    fixtures.insertTranslation("진격의 거인: 최종장", "Attack on Titan: Final Season"))
                .withCoverAssetKey("covers/c.jpg"));
    animeD =
        fixtures.insertAnime(AnimeRow.closed(fixtures.insertTranslation("미게시 작품", "Unpublished")));
    insertAlias(animeA, "강철연금", "abbreviation", null);
    insertAlias(animeA, "FMA", "abbreviation", null);
    insertAlias(animeA, "Hagane no Renkinjutsushi", "romaji", null);
    // 원제(jp) 축 — translation에 jp_text가 없어 별칭이 흡수한다(클래스 주석).
    insertAlias(animeA, "鋼の錬金術師", "official", "ja");
    insertAlias(animeD, "미게시별칭", "synonym", null);
  }

  @AfterEach
  void tearDown() {
    databaseCleaner.clear();
  }

  @Nested
  @DisplayName("목록 조회")
  class Listing {

    @Test
    @DisplayName("#1·#2 — 게시 작품이 표시 제목 가나다순으로 전량 반환된다")
    void returnsPublishedAnimeInTitleOrder() {
      assertThat(animeIds("ko", null)).containsExactly(animeA, animeB, animeC);
    }

    @Test
    @DisplayName("#1 — 표시 제목이 요청 언어로 해소된다")
    void resolvesTitleByRequestedLanguage() {
      // 순서가 표시 언어의 제목을 따르므로 첫 카드가 아니라 같은 작품의 카드끼리 견준다.
      assertThat(cardOf(items("ko", null), animeA).get("title").asText()).isEqualTo("강철의 연금술사");
      assertThat(cardOf(items("en", null), animeA).get("title").asText())
          .isEqualTo("Fullmetal Alchemist");
    }

    @Test
    @DisplayName("#3 — 미게시분은 응답에 도달하지 않고 publish_status 필드도 없다")
    void excludesUnpublishedWithoutStatusField() {
      assertThat(animeIds("ko", null)).doesNotContain(animeD);
      assertThat(bodyOf("ko", null)).doesNotContain("publish_status", "publishStatus");
    }

    @Test
    @DisplayName("#5 — nullable 필드 결측은 그 필드만 null이고 카드는 정상이다")
    void nullableFieldsDegradeGracefully() {
      JsonNode third = items("ko", null).get(2);
      assertThat(third.get("animeId").asLong()).isEqualTo(animeC);
      assertThat(third.get("genreCode").isNull()).isTrue();
      assertThat(third.get("totalEpisodes").isNull()).isTrue();
      assertThat(third.get("title").asText()).isNotBlank();
    }

    @Test
    @DisplayName("#6 — coverAssetUrl은 서버가 base를 붙인 절대 URL이다")
    void coverAssetUrlIsAssembledByServer() {
      assertThat(firstItem("ko", null).get("coverAssetUrl").asText())
          .isEqualTo("https://cdn.test.example/" + COVER_A);
    }

    @Test
    @DisplayName("#7 — 게시 작품 0건이면 빈 배열이다 — 오류가 아니다")
    void emptyCatalogReturnsEmptyItems() {
      jdbcTemplate.update("UPDATE anime SET publish_status = 'closed'");
      assertThat(animeIds("ko", null)).isEmpty();
    }

    @Test
    @DisplayName("#9 — 요청 언어 표시 제목이 결측이면 500이다 — 폴백 없음")
    void missingDisplayTitleFailsLoudly() {
      jdbcTemplate.update("UPDATE translation SET ko_text = NULL WHERE id = ?", translationA);
      assertThat(get("ko", null)).hasStatus(500);
    }

    @Test
    @DisplayName("#44 — lang 화이트리스트 밖·부재는 400이다")
    void rejectsInvalidLang() {
      assertThat(mvc.get().uri("/v1/anime").param("lang", "ja").exchange()).hasStatus(400);
      assertThat(mvc.get().uri("/v1/anime").exchange()).hasStatus(400);
    }
  }

  @Nested
  @DisplayName("검색 — 매칭·등급·정렬")
  class Search {

    @Test
    @DisplayName("#13 — 부분 일치는 전방 일치 한정이 아니다")
    void partialMatchIsNotPrefixOnly() {
      assertThat(animeIds("ko", "연금")).containsExactly(animeA);
    }

    @Test
    @DisplayName("#14·#15 — 표시 언어와 다른 축·원제 축(별칭 흡수)으로도 찾는다")
    void matchesAcrossLanguageAxes() {
      assertThat(animeIds("ko", "Fullmetal")).containsExactly(animeA);
      assertThat(animeIds("ko", "鋼の")).containsExactly(animeA);
    }

    @Test
    @DisplayName("#16·#17·#18 — 별칭 완전 일치·대소문자·전방 일치")
    void matchesAliases() {
      assertThat(animeIds("ko", "강철연금")).containsExactly(animeA);
      assertThat(animeIds("ko", "fma")).containsExactly(animeA);
      assertThat(animeIds("ko", "Hagane")).containsExactly(animeA);
    }

    @Test
    @DisplayName("#19 — 별칭 없는 작품은 공식 제목만으로 판정된다")
    void animeWithoutAliasesMatchByTitleOnly() {
      assertThat(animeIds("ko", "진격")).containsExactly(animeB, animeC);
    }

    @Test
    @DisplayName("#20 — 제목·별칭 동시 매칭도 카드는 한 장이다")
    void duplicateMatchesCollapseToOneRow() {
      assertThat(animeIds("ko", "연금")).hasSize(1);
    }

    @Test
    @DisplayName("#21 — 등급 정렬이 제목·id를 이긴다 (B·C·A)")
    void gradeOrderBeatsTitleAndIdOrder() {
      // "a": B·C는 en 제목 전방(Attack...→등급1), A는 en 제목 중간(등급2) — 제목으로도 id로도 A가 앞이지만 등급이 이긴다.
      assertThat(animeIds("ko", "a")).containsExactly(animeB, animeC, animeA);
    }

    @Test
    @DisplayName("#10 — 검색 축 결측은 실패가 아니다 — 그 축만 빠진다")
    void nullSearchAxisIsSilentlySkipped() {
      jdbcTemplate.update("UPDATE translation SET en_text = NULL WHERE id = ?", translationA);
      assertThat(animeIds("ko", "강철")).containsExactly(animeA);
    }

    @Test
    @DisplayName("#4 — 미게시 작품은 별칭이 매칭돼도 결과에 없다")
    void publishFilterBeatsAliasMatch() {
      assertThat(animeIds("ko", "미게시별칭")).isEmpty();
    }

    @Test
    @DisplayName("결과 없음은 200 + 빈 배열이다")
    void noMatchReturnsEmptyItems() {
      assertThat(animeIds("ko", "zzzz")).isEmpty();
    }

    @Test
    @DisplayName("#34 — 매칭 정보가 응답에 없다 — 스키마가 목록과 동일하다")
    void responseSchemaIsIdenticalToListing() {
      Set<String> expected =
          Set.of(
              "animeId",
              "title",
              "coverAssetUrl",
              "genreCode",
              "totalEpisodes",
              "recentView",
              "hasViewableGuide",
              "listBadge");
      assertThat(fieldNames(firstItem("ko", null))).isEqualTo(expected);
      assertThat(fieldNames(firstItem("ko", "강철연금"))).isEqualTo(expected);
    }
  }

  @Nested
  @DisplayName("검색 — 정규화 규칙 (케이스 표가 규칙의 정본)")
  class Normalization {

    @ParameterizedTest(name = "q=\"{0}\" → A 매칭")
    @ValueSource(
        strings = {"FULLMETAL", "Ｆｕｌｌｍｅｔａｌ", "  연금  ", "강철 연금", "fullmetal-alchemist", "강철의연금술사"})
    @DisplayName("#22~#27 — 대소문자·NFKC 전각·공백·구두점이 정규화된다")
    void normalizationCases(String q) {
      assertThat(animeIds("ko", q)).containsExactly(animeA);
    }

    @ParameterizedTest(name = "q=\"{0}\" → 전량 반환")
    @ValueSource(strings = {"", "   ", "!!!"})
    @DisplayName("#28·#29·#53 — 빈·공백·구두점만 검색어는 전량 반환이다 — 400도 0건도 아니다")
    void emptyNormalizedQueryReturnsAll(String q) {
      assertThat(animeIds("ko", q)).containsExactly(animeA, animeB, animeC);
    }

    @Test
    @DisplayName("#30 — 패턴 메타문자는 와일드카드로 해석되지 않는다")
    void patternMetaCharactersAreNotWildcards() {
      assertThat(animeIds("ko", "100%")).isEmpty();
      assertThat(animeIds("ko", "a_b")).isEmpty();
    }

    @Test
    @DisplayName("#32 — 검색어 101자는 400이다")
    void rejectsOverlongQuery() {
      assertThat(get("ko", "가".repeat(101))).hasStatus(400);
    }

    @Test
    @DisplayName("#48 — 일본어 중점이 구두점으로 제거된다 (변형 픽스처)")
    void japaneseMiddleDotIsRemoved() {
      long id = insertVariantAnime("ドラゴンボールZ・改");
      assertThat(animeIds("ko", "ドラゴンボールz改")).contains(id);
    }

    @Test
    @DisplayName("#49 — 일본어 괄호·읽점이 제거된다 (변형 픽스처)")
    void japaneseBracketsAreRemoved() {
      long id = insertVariantAnime("「鋼」の錬金術師");
      assertThat(animeIds("ko", "鋼の錬金術師")).contains(id);
    }

    @Test
    @DisplayName("#50 — 비ASCII 대문자가 케이스폴딩된다 (변형 픽스처)")
    void nonAsciiUppercaseIsCaseFolded() {
      long id = insertVariantAnime("Pokémon");
      assertThat(animeIds("ko", "POKÉMON")).contains(id);
    }

    @Test
    @DisplayName("#51 — 장음 부호는 제거되지 않는다 — 의도된 동작")
    void longVowelMarkIsKept() {
      insertVariantAnime("セーラームーン");
      assertThat(animeIds("ko", "セラムン")).isEmpty();
    }

    @Test
    @DisplayName("#52 — 띄어 친 여러 단어는 연속 부분 문자열로만 매칭된다 — 회귀 고정")
    void multiWordQueryIsContiguousSubstringOnly() {
      assertThat(animeIds("ko", "진격 거인")).isEmpty();
    }
  }

  private MvcTestResult get(String lang, String q) {
    var request = mvc.get().uri("/v1/anime");
    if (lang != null) {
      request = request.param("lang", lang);
    }
    if (q != null) {
      request = request.param("q", q);
    }
    return request.exchange();
  }

  private String bodyOf(String lang, String q) {
    MvcTestResult result = get(lang, q);
    assertThat(result).hasStatusOk();
    try {
      return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  private JsonNode items(String lang, String q) {
    return objectMapper.readTree(bodyOf(lang, q)).get("items");
  }

  private JsonNode firstItem(String lang, String q) {
    JsonNode items = items(lang, q);
    assertThat(items.size()).isPositive();
    return items.get(0);
  }

  private static JsonNode cardOf(JsonNode items, long animeId) {
    return StreamSupport.stream(items.spliterator(), false)
        .filter(item -> item.get("animeId").asLong() == animeId)
        .findFirst()
        .orElseThrow();
  }

  private List<Long> animeIds(String lang, String q) {
    return StreamSupport.stream(items(lang, q).spliterator(), false)
        .map(item -> item.get("animeId").asLong())
        .toList();
  }

  private Set<String> fieldNames(JsonNode node) {
    List<String> names = new ArrayList<>();
    node.properties().forEach(entry -> names.add(entry.getKey()));
    return Set.copyOf(names);
  }

  private void insertAlias(long animeId, String alias, String kind, String langCode) {
    jdbcTemplate.update(
        "INSERT INTO anime_alias (anime_id, alias, alias_kind, lang_code, source_kind)"
            + " VALUES (?, ?, ?, ?, 'admin')",
        animeId,
        alias,
        kind,
        langCode);
  }

  /** 격리된 변형 픽스처 — ko 제목 자리에 검증 대상 문자열을 넣는다(표시 경로가 500을 내지 않게 항상 채운다). */
  private long insertVariantAnime(String koTitle) {
    return fixtures.insertAnime(AnimeRow.opened(fixtures.insertTranslation(koTitle, "Variant")));
  }
}
