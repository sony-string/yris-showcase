package com.yris.core.anime;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.ReadingHistoryIntegrationTestSupport;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * SPEC-FDH-27-entry §4 BE 케이스(B1~B6) — {@code recentView} 동봉·선택적 인증·무쓰기.
 *
 * <p>세션·작품 축·이력 이벤트 배선은 읽음 이력 통합 테스트의 support를 그대로 쓴다 — 실제 가입 플로로 AT를 얻어야 "무효 AT 401"(B3)이 진짜 검증이
 * 된다.
 */
class AnimeEntryIntegrationTest extends ReadingHistoryIntegrationTestSupport {

  @Autowired private ObjectMapper objectMapper;

  @Test
  @DisplayName("B1 — 헤더 없으면 200 익명이고 recentView는 전부 null이다")
  void anonymousRequestGetsNullRecentViews() {
    JsonNode items = items(get(null, null));
    assertThat(items.size()).isEqualTo(2);
    items.forEach(item -> assertThat(item.get("recentView").isNull()).isTrue());
  }

  @Test
  @DisplayName("B2 — 유효 AT면 최근 조회가 있는 작품에만 recentView가 부착된다")
  void recentViewIsAttachedPerAnime() {
    history.recentViewEvent(userId, frieren, 1, 8, Instant.now());
    JsonNode items = items(get(session.accessToken(), null));
    JsonNode frierenCard = cardOf(items, frieren);
    assertThat(frierenCard.get("recentView").get("seasonNumber").asInt()).isEqualTo(1);
    assertThat(frierenCard.get("recentView").get("episodeNumber").asInt()).isEqualTo(8);
    assertThat(cardOf(items, konosuba).get("recentView").isNull()).isTrue();
  }

  @Test
  @DisplayName("B3 — 헤더가 있으나 검증에 실패하면 401 unauthenticated다 — 익명으로 흡수하지 않는다")
  void invalidTokenIsRejectedNotAbsorbed() {
    assertThat(get("invalid-token", null)).hasStatus(401);
  }

  @Test
  @DisplayName("B4 — 이력 0건 로그인은 익명과 같은 형태다(전부 null)")
  void loginWithoutHistoryLooksLikeAnonymous() {
    JsonNode items = items(get(session.accessToken(), null));
    items.forEach(item -> assertThat(item.get("recentView").isNull()).isTrue());
  }

  @Test
  @DisplayName("B5 — 검색 결과에도 recentView가 동봉된다")
  void searchResultsCarryRecentView() {
    history.recentViewEvent(userId, frieren, 2, 3, Instant.now());
    JsonNode items = items(get(session.accessToken(), "프리렌"));
    assertThat(items.size()).isEqualTo(1);
    assertThat(items.get(0).get("recentView").get("seasonNumber").asInt()).isEqualTo(2);
    assertThat(items.get(0).get("recentView").get("episodeNumber").asInt()).isEqualTo(3);
  }

  @Test
  @DisplayName("B6 — 이 조회는 어느 축에도 쓰지 않는다")
  void listingWritesNothing() {
    history.recentViewEvent(userId, frieren, 1, 8, Instant.now());
    List<?> recentBefore = history.recentViewRows(userId);
    List<?> progressBefore = history.progressRows(userId);
    get(session.accessToken(), null);
    get(null, "프리렌");
    assertThat(history.recentViewRows(userId)).hasSameSizeAs(recentBefore);
    assertThat(history.progressRows(userId)).hasSameSizeAs(progressBefore);
  }

  private MvcTestResult get(String accessToken, String q) {
    var request = mvc.get().uri("/v1/anime").param("lang", "ko");
    if (accessToken != null) {
      request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
    }
    if (q != null) {
      request = request.param("q", q);
    }
    return request.exchange();
  }

  private JsonNode items(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    try {
      return objectMapper
          .readTree(
              result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
          .get("items");
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private JsonNode cardOf(JsonNode items, long animeId) {
    for (JsonNode item : items) {
      if (item.get("animeId").asLong() == animeId) {
        return item;
      }
    }
    throw new IllegalStateException("응답에 없는 작품이다: " + animeId);
  }
}
