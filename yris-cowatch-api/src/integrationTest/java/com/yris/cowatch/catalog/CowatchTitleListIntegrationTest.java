package com.yris.cowatch.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.NullNode;

/**
 * 작품 목록·검색 {@code GET /v1/cowatch/titles}.
 *
 * <p>순서는 일치 순위 → 가이드 있는 작품 → 한국어 이름 → ID다.
 */
class CowatchTitleListIntegrationTest extends CatalogIntegrationTestSupport {

  private static final String LIST = "/v1/cowatch/titles";

  private JsonNode list(String query) {
    return query == null ? getOk(LIST) : getOk(LIST + "?query={query}", query);
  }

  private static List<Long> ids(JsonNode body) {
    return body.get("items")
        .valueStream()
        .map(item -> item.get("cowatchTitleId").asLong())
        .toList();
  }

  @Nested
  @DisplayName("목록")
  class Listing {

    @Test
    @DisplayName("#39 — 공개 작품만 나가고 이은 작품은 animeId를, 잇지 않은 작품은 null을 싣는다")
    void publishedOnly() {
      long frieren = rows.title("장송의 프리렌", "Frieren").anime(3).insert();
      long spy = rows.title("스파이 패밀리", "SPY×FAMILY").anime(5).insert();
      long returner = rows.title("귀환자의 마법은 특별해야 합니다", null).insert();
      rows.title("비공개 작품", null).unpublished().insert();

      JsonNode body = list(null);

      assertThat(ids(body)).containsExactlyInAnyOrder(frieren, spy, returner);
      assertThat(body.get("items").valueStream())
          .allSatisfy(
              item -> {
                long id = item.get("cowatchTitleId").asLong();
                if (id == returner) {
                  assertThat(item.get("animeId")).isEqualTo(NullNode.getInstance());
                } else {
                  assertThat(item.get("animeId").asLong()).isEqualTo(id == frieren ? 3 : 5);
                }
              });
      assertThat(
              List.of(
                  body.get("page").asInt(), body.get("size").asInt(), body.get("total").asInt()))
          .containsExactly(1, 20, 3);
    }

    @Test
    @DisplayName("#55 — 항목의 키는 cowatchTitleId·animeId·title·coverAssetUrl뿐이고 가이드 여부 칸이 없다")
    void itemKeys() {
      rows.title("작품", null).insert();

      JsonNode body = list(null);

      assertThat(body.propertyNames()).containsExactlyInAnyOrder("items", "page", "size", "total");
      JsonNode item = body.get("items").get(0);
      assertThat(item.propertyNames())
          .containsExactlyInAnyOrder("cowatchTitleId", "animeId", "title", "coverAssetUrl");
      assertThat(item.get("title").propertyNames()).containsExactlyInAnyOrder("ko", "en");
    }

    @Test
    @DisplayName("#48 — 공개 21건은 1쪽 20건, 2쪽 1건이고 total은 둘 다 21이다")
    void pages() {
      IntStream.rangeClosed(1, 21).forEach(n -> rows.title("작품 " + n, null).insert());

      JsonNode first = getOk(LIST + "?page=1");
      JsonNode second = getOk(LIST + "?page=2");

      assertThat(first.get("items")).hasSize(20);
      assertThat(second.get("items")).hasSize(1);
      assertThat(first.get("total").asInt()).isEqualTo(21);
      assertThat(second.get("total").asInt()).isEqualTo(21);
      assertThat(Stream.concat(ids(first).stream(), ids(second).stream()).distinct()).hasSize(21);
    }

    @Test
    @DisplayName("#45a — 가이드 있는 작품이 이름 순으로 둘째 쪽에 갈 자리여도 첫 쪽 맨 앞에 온다")
    void guideFirstAcrossPages() {
      long aot = rows.title("진격의 거인", "Attack on Titan").anime(3).insert();
      long alya = rows.title("가끔씩 툭하고 러시아어로 부끄러워하는 옆자리의 아랴 양", null).insert();
      long jujutsu = rows.title("주술회전", "JUJUTSU KAISEN").anime(8).insert();
      long demonSlayer = rows.title("귀멸의 칼날", null).insert();
      IntStream.rangeClosed(1, 17).forEach(n -> rows.title("나무 %02d".formatted(n), null).insert());

      JsonNode first = getOk(LIST + "?page=1");
      JsonNode second = getOk(LIST + "?page=2");

      assertThat(ids(first).subList(0, 4)).containsExactly(jujutsu, aot, alya, demonSlayer);
      assertThat(ids(second)).doesNotContain(jujutsu, aot).hasSize(1);
      assertThat(first.get("total").asInt()).isEqualTo(21);
    }

    @Test
    @DisplayName("#45b — 이름은 한국어 가나다순이고, 영어 이름만 있는 작품은 한글 이름 뒤다")
    void koreanNameOrder() {
      long arcane = rows.title(null, "Arcane").insert();
      long bisque = rows.title("그 비스크 돌은 사랑을 한다", "My Dress-Up Darling").insert();
      long solo = rows.title("나 혼자만 레벨업", "Solo Leveling").insert();
      long alya = rows.title("가끔씩 툭하고 러시아어로 부끄러워하는 옆자리의 아랴 양", null).insert();
      long cat = rows.title("담배 고양이", "Chainsmoker Cat").insert();
      long demonSlayer = rows.title("귀멸의 칼날", null).insert();

      assertThat(ids(list(null))).containsExactly(alya, demonSlayer, bisque, solo, cat, arcane);
    }

    @Test
    @DisplayName("#49 — 범위 밖 쪽은 200, 빈 items, 실제 total이다")
    void pageOutOfRange() {
      IntStream.rangeClosed(1, 21).forEach(n -> rows.title("작품 " + n, null).insert());

      JsonNode body = getOk(LIST + "?page=9");

      assertThat(body.get("items")).isEmpty();
      assertThat(body.get("page").asInt()).isEqualTo(9);
      assertThat(body.get("total").asInt()).isEqualTo(21);
    }
  }

  @Nested
  @DisplayName("검색")
  class Search {

    @Test
    @DisplayName("#40 — 검색어에 맞는 작품만 나간다")
    void matches() {
      long returner =
          rows.title("귀환자의 마법은 특별해야 합니다", "A Returner's Magic Should Be Special").insert();
      rows.title("장송의 프리렌", "Frieren").insert();

      JsonNode body = list("귀환자");

      assertThat(ids(body)).containsExactly(returner);
      assertThat(body.get("total").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("#41 — 완전 → 앞부분 → 부분 일치 순이다")
    void rank() {
      long partial = rows.title("장송의 프리렌", null).insert();
      long prefix = rows.title("프리렌 2기", null).insert();
      long exact = rows.title("프리렌", null).insert();

      assertThat(ids(list("프리렌"))).containsExactly(exact, prefix, partial);
    }

    @Test
    @DisplayName("#45c — 일치 순위가 가이드보다 먼저이고, 같은 순위 안에서는 가이드 있는 작품이 먼저다")
    void rankBeforeGuide() {
      long partial = rows.title("귀멸의 칼날", null).insert();
      long guidedPartial = rows.title("무한의 칼날", null).anime(5).insert();
      long exact = rows.title("칼날", null).insert();

      assertThat(ids(list("칼날"))).containsExactly(exact, guidedPartial, partial);
    }

    @Test
    @DisplayName("#42 — 같은 순위·같은 이름은 cowatchTitleId 순이다")
    void sameNameById() {
      long first = rows.title("같은 이름", null).insert();
      long second = rows.title("같은 이름", null).insert();

      assertThat(ids(list("같은"))).containsExactly(first, second);
    }

    static Stream<Arguments> normalizedQueries() {
      return Stream.of(
          Arguments.of("장송의프리렌", "frieren"),
          Arguments.of("FRIEREN", "frieren"),
          Arguments.of("Ｆｒｉｅｒｅｎ", "frieren"),
          Arguments.of("spyfamily", "spy"),
          Arguments.of("최애의아이", "oshi"));
    }

    @ParameterizedTest(name = "#43 \"{0}\" → {1}")
    @MethodSource("normalizedQueries")
    @DisplayName("#43 — 검색어와 작품명을 같은 규칙으로 정규화해 맞춘다")
    void normalized(String query, String expected) {
      long frieren = rows.title("장송의 프리렌", "Frieren: Beyond Journey's End").insert();
      long spy = rows.title("SPY×FAMILY 스파이 패밀리", null).insert();
      long oshi = rows.title("【최애의 아이】", null).insert();

      long expectedId =
          switch (expected) {
            case "frieren" -> frieren;
            case "spy" -> spy;
            default -> oshi;
          };
      assertThat(ids(list(query))).containsExactly(expectedId);
    }

    @Test
    @DisplayName("#44 — 한·영 이름이 둘 다 맞아도 한 번만 나간다")
    void bothLanguagesOnce() {
      long title = rows.title("Frieren 극장판", "Frieren Movie").insert();

      JsonNode body = list("frieren");

      assertThat(ids(body)).containsExactly(title);
      assertThat(body.get("total").asInt()).isEqualTo(1);
    }

    @ParameterizedTest(name = "#45 검색어 \"{0}\"")
    @ValueSource(strings = {"", "   ", "!!!"})
    @DisplayName("#45 — 검색어가 없거나 정규화 뒤 비면 대상 전부, 이름 없는 작품 맨 뒤, 같은 이름은 ID 순이다")
    void emptyQuery(String query) {
      long nameless = rows.title(null, "  ").insert();
      long same1 = rows.title("같은 이름", null).insert();
      long other = rows.title(null, "English Only").insert();
      long same2 = rows.title("같은 이름", null).insert();

      List<Long> ids = ids(list(query));

      assertThat(ids).containsExactlyInAnyOrder(nameless, same1, other, same2);
      assertThat(ids.getLast()).isEqualTo(nameless);
      assertThat(ids.indexOf(same1)).isLessThan(ids.indexOf(same2));
    }

    @Test
    @DisplayName("#46 — % 와 _ 는 와일드카드가 아니다")
    void patternCharacters() {
      long percent = rows.title("100% 오렌지", null).insert();
      rows.title("10점 만점", null).insert();
      long underscore = rows.title("a_b 이야기", null).insert();
      rows.title("axb 이야기", null).insert();

      assertThat(ids(list("100%"))).containsExactly(percent);
      assertThat(ids(list("a_b"))).containsExactly(underscore);
    }

    @Test
    @DisplayName("#47 — 이름이 맞아도 비공개·지운 작품은 검색에 없다")
    void hiddenTitles() {
      long visible = rows.title("프리렌 공개", null).insert();
      rows.title("프리렌 비공개", null).unpublished().insert();
      long deleted = rows.title("프리렌 삭제", null).unpublished().insert();
      jdbc.sql("UPDATE cowatch_title SET deleted_at = now() WHERE id = ?").param(deleted).update();

      JsonNode body = list("프리렌");

      assertThat(ids(body)).containsExactly(visible);
      assertThat(body.get("total").asInt()).isEqualTo(1);
    }

    @Test
    @DisplayName("#53 — 맞는 작품이 없으면 200, 빈 items, total 0이다")
    void noMatch() {
      rows.title("장송의 프리렌", null).insert();

      JsonNode body = list("없는작품");

      assertThat(body.get("items")).isEmpty();
      assertThat(body.get("total").asInt()).isZero();
    }
  }
}
