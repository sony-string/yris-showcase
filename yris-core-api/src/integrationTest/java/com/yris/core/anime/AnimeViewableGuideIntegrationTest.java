package com.yris.core.anime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import com.yris.core.support.GuideIntegrationTestSupport;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * SPEC-FDH-27-entry §4 BE 케이스(B7~B12) — 목록·검색 응답의 {@code hasViewableGuide} 동봉.
 *
 * <p>게시본 저장소와 실패 주입용 스파이는 가이드 통합 테스트의 support를 그대로 쓴다 — 스파이를 여기 따로 두면 컨텍스트가 하나 더 뜬다({@link
 * GuideIntegrationTestSupport}의 같은 사유). 지연·미처리 키·101건(B13~B15)은 단위 테스트가 본다.
 */
class AnimeViewableGuideIntegrationTest extends GuideIntegrationTestSupport {

  /** 부모 축의 통산 회차 수 — 시즌 2 × 회차 12. */
  private static final int TOTAL_EPISODES = 24;

  @Autowired private ObjectMapper objectMapper;
  @Autowired private MeterRegistry meterRegistry;

  @Test
  @DisplayName("B7 — 게시본이 있고 회차가 공개된 작품은 true이고, 작품 메타 아이템이 없는 작품은 false다")
  void flagFollowsTheMetaItem() {
    views.putMeta(frieren, 14);

    JsonNode items = items(get(null));

    assertThat(cardOf(items, frieren).get("hasViewableGuide").asBoolean()).isTrue();
    assertThat(cardOf(items, konosuba).get("hasViewableGuide").isBoolean()).isTrue();
    assertThat(cardOf(items, konosuba).get("hasViewableGuide").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("B8 — 게시본이 있어도 회차가 전부 가려진 작품은 false다")
  void everyEpisodeClosed() {
    views.putMeta(frieren, 14);
    closeEpisodes(frieren, 1, TOTAL_EPISODES);

    JsonNode card = cardOf(items(get(null)), frieren);

    assertThat(card.get("hasViewableGuide").isBoolean()).isTrue();
    assertThat(card.get("hasViewableGuide").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("B9 — 공개된 회차가 게시 상한 밖에만 있으면 false다")
  void openedOnlyBeyondTheCeiling() {
    views.putMeta(frieren, 3);
    closeEpisodes(frieren, 1, 3);

    JsonNode card = cardOf(items(get(null)), frieren);

    assertThat(card.get("hasViewableGuide").isBoolean()).isTrue();
    assertThat(card.get("hasViewableGuide").asBoolean()).isFalse();
  }

  @Test
  @DisplayName("B10 — 게시 상한 이내에 공개된 회차가 하나라도 있으면 true다")
  void oneOpenedEpisodeWithinTheCeiling() {
    views.putMeta(frieren, 14);
    closeEpisodes(frieren, 1, 13);

    assertThat(cardOf(items(get(null)), frieren).get("hasViewableGuide").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("B11 — 검색 결과에도 가이드 열람 가능 여부가 동봉된다")
  void searchResultsCarryTheFlag() {
    views.putMeta(frieren, 14);

    JsonNode items = items(get("프리렌"));

    assertThat(items.size()).isEqualTo(1);
    assertThat(items.get(0).get("hasViewableGuide").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("B12 — 저장소 조회가 예외로 끝나면 200·목록 정상·전 카드 null이고 지표 reason:dynamodb가 오른다")
  void failedLookupKeepsTheListAlive() {
    views.putMeta(frieren, 14);
    doReturn(
            CompletableFuture.failedFuture(
                DynamoDbException.builder().message("throttled").build()))
        .when(viewRepository)
        .findPublishedCeilings(anyList());
    double before = unavailableCount();

    JsonNode items = items(get(null));

    assertThat(items.size()).isEqualTo(2);
    items.forEach(item -> assertThat(item.get("hasViewableGuide").isNull()).isTrue());
    assertThat(unavailableCount()).isEqualTo(before + 1);
  }

  @Test
  @DisplayName("B12 — 요청 조립 단계에서 동기로 던져도 같은 결과다(200·null)")
  void synchronousThrowKeepsTheListAlive() {
    doThrow(DynamoDbException.builder().message("bad request").build())
        .when(viewRepository)
        .findPublishedCeilings(anyList());

    JsonNode items = items(get(null));

    assertThat(items.size()).isEqualTo(2);
    items.forEach(item -> assertThat(item.get("hasViewableGuide").isNull()).isTrue());
  }

  @Test
  @DisplayName("판정하지 못한 작품은 볼 수 있는 쪽으로 다룬다 — 강조가 켜진 작품이 맨 앞에 서고 listBadge가 그대로 나간다")
  void unknownViewabilityKeepsTheBadge() {
    jdbcTemplate.update("update anime set list_badge = 'new' where id = ?", konosuba);
    doReturn(
            CompletableFuture.failedFuture(
                DynamoDbException.builder().message("throttled").build()))
        .when(viewRepository)
        .findPublishedCeilings(anyList());

    JsonNode items = items(get(null));

    // 강조가 없으면 「장송의 프리렌」이 「코노스바」보다 앞이다 — 강조 묶음이 그 순서를 뒤집는다.
    assertThat(items.get(0).get("animeId").asLong()).isEqualTo(konosuba);
    assertThat(items.get(0).get("hasViewableGuide").isNull()).isTrue();
    assertThat(items.get(0).get("listBadge").asText()).isEqualTo("new");
    assertThat(items.get(1).get("animeId").asLong()).isEqualTo(frieren);
    assertThat(items.get(1).get("listBadge").isNull()).isTrue();
  }

  /** 통산 {@code from}~{@code to}화를 가린다 — 부모 축은 통산 번호가 빈틈없이 이어진다. */
  private void closeEpisodes(long animeId, int from, int to) {
    jdbcTemplate.update(
        "update episode set publish_status = 'closed'"
            + " where anime_id = ? and absolute_number between ? and ?",
        animeId,
        from,
        to);
  }

  private MvcTestResult get(String q) {
    var request = mvc.get().uri("/v1/anime").param("lang", "ko");
    if (q != null) {
      request = request.param("q", q);
    }
    return request.exchange();
  }

  private JsonNode items(MvcTestResult result) {
    assertThat(result).hasStatusOk();
    try {
      return objectMapper
          .readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
          .get("items");
    } catch (UnsupportedEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  private static JsonNode cardOf(JsonNode items, long animeId) {
    return StreamSupport.stream(items.spliterator(), false)
        .filter(item -> item.get("animeId").asLong() == animeId)
        .findFirst()
        .orElseThrow();
  }

  private double unavailableCount() {
    var counter =
        meterRegistry
            .find("yris.guide.viewability.unavailable")
            .tag("reason", "dynamodb")
            .counter();
    return counter == null ? 0 : counter.count();
  }
}
