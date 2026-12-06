package com.yris.cowatch.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;

/** 로비 검색·커서 — 정규화·길이·검색 페이지·커서 형식과 조건 묶임. */
class LobbySearchIntegrationTest extends LobbyIntegrationTestSupport {

  private static String nfd(String text) {
    return Normalizer.normalize(text, Normalizer.Form.NFD);
  }

  private static String encodeCursor(String json) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  static JsonNode decodeCursor(String cursor) {
    return JSON.readTree(Base64.getUrlDecoder().decode(cursor));
  }

  @Nested
  @DisplayName("검색")
  class Search {

    @Test
    @DisplayName("방제나 작품명에 검색어가 든 방만, 작품 필터와 함께 적용하고 총수는 일치 수다")
    void searchesWithFilter() {
      String titled = seed(a1("3기 정주행"));
      String other = seed(a1("같이 봐요"));
      seed(a1("예시 정주행").onA2());

      MvcTestResult result = lobby("title", "정주행", "cowatchTitleId", "17");

      assertThat(roomIds(result)).containsExactly(titled).doesNotContain(other);
      assertThat(total(result)).isEqualTo(1);
    }

    @Test
    @DisplayName("방제에 없어도 영어·한국어 작품명에 들면 일치하고, 영어 이름이 없는 작품은 한국어로만 대조한다")
    void matchesBothTitleLanguages() {
      String a1 = seed(a1("같이 봐요"));
      String a2 = seed(a1("같이 봐요").onA2());

      assertThat(roomIds(lobby("title", "attackon"))).containsExactly(a1);
      assertThat(roomIds(lobby("title", "진격"))).containsExactly(a1);
      MvcTestResult english = lobby("title", "example");
      assertThat(english).hasStatusOk();
      assertThat(roomIds(english)).doesNotContain(a2);
      assertThat(roomIds(lobby("title", "예시"))).containsExactly(a2);
    }

    @Test
    @DisplayName("띄어쓰기·대소문자·NFD·전각 공백·줄 바꿈 없는 공백이 달라도 같은 방에 일치한다")
    void normalizesBothSides() {
      String abc = seed(a1("abc 방"));
      String nfdTitle = seed(a1(nfd("정주행 달려요")));
      String nfcTitle = seed(a1("주말 몰아보기"));

      assertThat(roomIds(lobby("title", "진격의거인")))
          .containsExactlyInAnyOrder(abc, nfdTitle, nfcTitle);
      assertThat(roomIds(lobby("title", nfd("몰아보기")))).containsExactly(nfcTitle);
      assertThat(roomIds(lobby("title", "ABC"))).containsExactly(abc);
      assertThat(roomIds(lobby("title", nfd("정주행")))).containsExactly(nfdTitle);
      assertThat(roomIds(lobby("title", "정주행"))).containsExactly(nfdTitle);
      assertThat(roomIds(lobby("title", "정주행　달 려요"))).containsExactly(nfdTitle);
    }

    @Test
    @DisplayName("작품명 두 언어가 모두 없는 방은 방제로만 대조하고 오류가 없다")
    void matchesTitleOnlyWhenAnimeUnnamed() {
      String unnamed = seed(a1("이름 없는 작품 방").onTitle(999));

      assertThat(roomIds(lobby("title", "이름없는"))).containsExactly(unnamed);
      assertThat(roomIds(lobby("title", "진격"))).isEmpty();
    }
  }

  @Nested
  @DisplayName("검색어 경계")
  class Boundaries {

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"   ", "   "})
    @DisplayName("공백만이면 검색하지 않은 것과 같다")
    void blankIsNoSearch(String title) {
      seedMany(3, i -> a1("방 " + i));

      assertThat(json(lobby("title", title))).isEqualTo(json(lobby()));
    }

    @Test
    @DisplayName("줄 바꿈 없는 공백만 51자여도 길이 검사 없이 검색하지 않은 것과 같다")
    void noBreakSpacesOnly() {
      seed(a1("방"));

      assertThat(json(lobby("title", " ".repeat(51)))).isEqualTo(json(lobby()));
    }

    static List<Arguments> lengths() {
      return List.of(
          Arguments.of("코드 포인트 50자", "가".repeat(50), 200),
          Arguments.of("51자", "가".repeat(51), 400),
          Arguments.of("가운데 공백 포함 51자", "가".repeat(20) + " ".repeat(6) + "가".repeat(25), 400),
          Arguments.of("앞뒤 공백 포함 55자", "  " + "가".repeat(50) + "   ", 200),
          Arguments.of("앞뒤 NBSP 포함 52자", " " + "가".repeat(50) + " ", 200),
          Arguments.of("NFD 60자, NFC 50자", nfd("가".repeat(10)) + "나".repeat(40), 200),
          Arguments.of("이모지 50개", "😀".repeat(50), 200));
    }

    @ParameterizedTest(name = "{0} → {2}")
    @MethodSource("lengths")
    @DisplayName("길이는 앞뒤를 걷고 NFC로 모은 뒤 공백을 빼기 전 코드 포인트로 잰다")
    void measuresLength(String label, String title, int status) {
      MvcTestResult result = lobby("title", title);

      assertThat(result.getResponse().getStatus()).isEqualTo(status);
      if (status == 400) {
        assertThat(problemType(result)).isEqualTo("invalid-request");
      }
    }
  }

  @Nested
  @DisplayName("검색 페이지")
  class SearchPaging {

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"viewer_count_desc", "created_at_desc"})
    @DisplayName("일치 30개는 일치한 방만 24개·6개로 이어지고, 첫 커서 점수는 24번째 일치 방의 점수이며 총수는 두 페이지 모두 30이다")
    void pagesMatchesOnly(String sort) {
      List<String> matched = new ArrayList<>();
      for (int i = 0; i < 30; i++) {
        matched.add(seed(a1("정주행 " + i).createdAt(Instant.now().minusSeconds(900 - i * 10L))));
        seed(a1("다른 방 " + i).onA2().createdAt(Instant.now().minusSeconds(895 - i * 10L)));
      }
      for (int i = 0; i < 30; i++) {
        viewerCounts.update(matched.get(i), i + 1);
      }

      MvcTestResult first = lobby("title", "정주행", "sort", sort);
      MvcTestResult second = lobby("title", "정주행", "sort", sort, "cursor", nextCursor(first));

      assertThat(roomIds(first)).hasSize(24);
      assertThat(roomIds(second)).hasSize(6);
      assertThat(nextCursor(second)).isNull();
      List<String> all = new ArrayList<>(roomIds(first));
      all.addAll(roomIds(second));
      assertThat(all).containsExactlyElementsOf(matched.reversed());
      assertThat(total(first)).isEqualTo(30);
      assertThat(total(second)).isEqualTo(30);
      String key =
          sort.startsWith("viewer")
              ? "cowatch:room:lobby:viewers:all"
              : "cowatch:room:lobby:created:all";
      Double score = redis.opsForZSet().score(key, roomIds(first).get(23));
      assertThat(decodeCursor(nextCursor(first)).get("s").asLong()).isEqualTo(score.longValue());
    }
  }

  @Nested
  @DisplayName("커서")
  class Cursor {

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = {
          "!!!",
          "bm90IGpzb24",
          "eyJzIjogMX0",
          "eyJxIjogIjAwMDAwMDAwIn0",
          "eyJzIjogMSwgInEiOiAiMDAwMDAwMCJ9"
        })
    @DisplayName("풀 수 없거나 모양이 틀린 커서는 400 invalid-request다")
    void rejectsMalformed(String cursor) {
      MvcTestResult result = lobby("cursor", cursor);

      assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
      assertThat(problemType(result)).isEqualTo("invalid-request");
    }

    @Test
    @DisplayName("조건 지문이 맞아도 점수가 정수가 아니면 400 invalid-request다 — 숫자 같은 문자열, 소수")
    void rejectsNonIntegerScore() {
      seedMany(25, i -> a1("방 " + i));
      JsonNode issued = decodeCursor(nextCursor(lobby()));
      String q = issued.get("q").asString();

      assertThat(
              lobby(
                  "cursor",
                  encodeCursor("{\"s\":" + issued.get("s").asLong() + ",\"q\":\"" + q + "\"}")))
          .hasStatusOk();
      for (String score : List.of("\"123\"", "1.5")) {
        MvcTestResult result =
            lobby("cursor", encodeCursor("{\"s\":" + score + ",\"q\":\"" + q + "\"}"));

        assertThat(result).as(score).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(problemType(result)).isEqualTo("invalid-request");
      }
    }

    @Test
    @DisplayName("검색 요청의 커서에는 s·q 두 키뿐이고 검색어 원문이 없다")
    void cursorCarriesNoQueryText() {
      seedMany(25, i -> a1("정주행 " + i));

      JsonNode body = decodeCursor(nextCursor(lobby("title", "정주행")));

      assertThat(body.propertyNames()).containsExactlyInAnyOrder("s", "q");
      assertThat(body.toString()).doesNotContain("정주행");
    }

    @Test
    @DisplayName("조건이 바뀐 커서는 400이다 — 정렬·작품·검색어")
    void rejectsOtherConditions() {
      seedMany(25, i -> a1("정주행 " + i));
      seedMany(25, i -> a1("예시 " + i).onA2());
      String viewers = nextCursor(lobby());
      String a1 = nextCursor(lobby("cowatchTitleId", "17"));
      String searched = nextCursor(lobby("title", "정주행"));

      for (MvcTestResult result :
          List.of(
              lobby("sort", "created_at_desc", "cursor", viewers),
              lobby("cowatchTitleId", "23", "cursor", a1),
              lobby("title", "정주", "cursor", searched))) {
        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(problemType(result)).isEqualTo("invalid-request");
      }
    }

    @Test
    @DisplayName("같은 조건을 다른 표면으로 보내면 커서가 이어진다 — 정렬 생략↔명시, 띄어쓰기, 공백만↔없음")
    void acceptsSameConditionsOnOtherSurface() {
      seedMany(25, i -> a1("방 " + i));

      assertThat(lobby("sort", "viewer_count_desc", "cursor", nextCursor(lobby()))).hasStatusOk();
      assertThat(lobby("title", "진격의거인", "cursor", nextCursor(lobby("title", "진격의 거인"))))
          .hasStatusOk();
      assertThat(lobby("cursor", nextCursor(lobby("title", "   ")))).hasStatusOk();
      assertThat(roomIds(lobby("cursor", nextCursor(lobby("title", "   "))))).hasSize(1);
    }

    @Test
    @DisplayName("검색어가 없는 요청의 커서도 두 키뿐이다")
    void plainCursorShape() {
      seedMany(25, i -> a1("방 " + i));

      assertThat(decodeCursor(nextCursor(lobby())).propertyNames())
          .containsExactlyInAnyOrder("s", "q");
      assertThat(nextCursor(lobby())).doesNotContain("=");
    }
  }
}
