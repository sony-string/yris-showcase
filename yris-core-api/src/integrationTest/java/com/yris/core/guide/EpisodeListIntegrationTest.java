package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.GuideIntegrationTestSupport;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.json.JsonPathValueAssert;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 회차 목록 조회 (SPEC-FDH-26-episode-dialog §4 B1~B6 · SPEC-FDH-112-web §4 케이스 71·72·74·75 ·
 * SPEC-FDH-12-core-api §4 케이스 1~7).
 *
 * <p>부모가 시즌 2 × 회차 12짜리 작품 둘(frieren·konosuba)을 준비한다. 통산 N은 S1E{k}=k · S2E{k}=12+k다. 게시 상한은
 * DynamoDB 작품 메타 아이템만 보므로 뷰 아이템(블록)은 심지 않는다. 케이스 73(메타 조회 실패)은 실패 주입이 컨텍스트를 가르므로 {@link
 * EpisodeListCeilingFailureIntegrationTest}에 있다.
 *
 * <p>B1~B6은 상한 필드가 붙기 전 규칙이다 — 그대로 통과하는 것이 케이스 75다.
 *
 * <p>통산 번호(FDH-12) 케이스 1~4는 아래에 따로 있고, 회귀 케이스 5~7은 기존 테스트가 그대로 받는다 — 5 = B2 · 6 = B3·B6 · 7 = B5.
 *
 * <p>회차 ID(SPEC-ext-chatbot-episode-id) 케이스 1도 아래에 있다. 케이스 2(기존 응답 불변)·3(공개 전 회차 생략)은 기존 테스트가 받는다.
 *
 * <p>표시 번호(SPEC-FDH-371-api) 케이스 4~7도 아래에 있다. 회귀 케이스 8은 기존 테스트가 그대로 받는다.
 */
class EpisodeListIntegrationTest extends GuideIntegrationTestSupport {

  @Autowired private MeterRegistry meterRegistry;

  private MvcTestResult getEpisodes(long animeId, String lang) {
    var request = mvc.get().uri("/v1/anime/{animeId}/episodes", animeId);
    if (lang != null) {
      request = request.param("lang", lang);
    }
    return request.exchange();
  }

  @Test
  @DisplayName("B1 — 시즌·회차가 오름차순으로 전량 실리고 제목은 요청 언어로 해소된다(없으면 null)")
  void b1() {
    setEpisodeTitle(frieren, 1, 3, "검의 마을", "Village of the Sword");

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying("$.seasons.length()", seasons -> seasons.assertThat().isEqualTo(2))
        .hasPathSatisfying("$.seasons[0].seasonNumber", season -> season.assertThat().isEqualTo(1))
        .hasPathSatisfying(
            "$.seasons[0].episodes.length()",
            episodes -> episodes.assertThat().isEqualTo(EPISODES_PER_SEASON))
        .hasPathSatisfying(
            "$.seasons[0].episodes[0].episodeNumber", number -> number.assertThat().isEqualTo(1))
        .hasPathSatisfying(
            "$.seasons[0].episodes[2].title", title -> title.assertThat().isEqualTo("검의 마을"))
        .hasPathSatisfying("$.seasons[0].episodes[0].title", title -> title.assertThat().isNull())
        .hasPathSatisfying("$.seasons[1].seasonNumber", season -> season.assertThat().isEqualTo(2));

    getEpisodes(frieren, "en")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[0].episodes[2].title",
            title -> title.assertThat().isEqualTo("Village of the Sword"));
  }

  @Test
  @DisplayName("B2 — 무인증 공개: Authorization 유무와 무관하게 같은 응답이다")
  void b2() throws Exception {
    String anonymous = getEpisodes(frieren, "ko").getMvcResult().getResponse().getContentAsString();
    String authenticated =
        mvc.get()
            .uri("/v1/anime/{animeId}/episodes", frieren)
            .param("lang", "ko")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
            .exchange()
            .getMvcResult()
            .getResponse()
            .getContentAsString();
    assertThat(authenticated).isEqualTo(anonymous);
  }

  @Test
  @DisplayName("B3 — 작품 부재·closed 작품은 404로 마스킹된다")
  void b3() {
    getEpisodes(999_999, "ko").assertThat().hasStatus(404);

    setPublishStatus("anime", frieren, "closed");
    getEpisodes(frieren, "ko").assertThat().hasStatus(404);
  }

  @Test
  @DisplayName("B4 — closed 회차만 목록에서 빠진다(404 아님 · 그 시즌은 남는다)")
  void b4() {
    setPublishStatus("episode", history.episodeId(frieren, 1, 5), "closed");

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying("$.seasons.length()", seasons -> seasons.assertThat().isEqualTo(2))
        .hasPathSatisfying(
            "$.seasons[0].episodes.length()",
            episodes -> episodes.assertThat().isEqualTo(EPISODES_PER_SEASON - 1))
        // 5화가 빠졌으므로 인덱스 4는 6화다.
        .hasPathSatisfying(
            "$.seasons[0].episodes[4].episodeNumber", number -> number.assertThat().isEqualTo(6))
        // 다른 시즌은 회차 축을 건드리지 않았으니 그대로다.
        .hasPathSatisfying(
            "$.seasons[1].episodes.length()",
            episodes -> episodes.assertThat().isEqualTo(EPISODES_PER_SEASON));
  }

  @Test
  @DisplayName("B5 — opened 회차가 하나도 없으면 200과 빈 seasons를 돌려준다")
  void b5() {
    jdbcTemplate.update("update episode set publish_status = 'closed' where anime_id = ?", frieren);

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying("$.seasons.length()", seasons -> seasons.assertThat().isEqualTo(0));
  }

  @Test
  @DisplayName("B6 — lang 누락·미지값은 400이다")
  void b6() {
    getEpisodes(frieren, null).assertThat().hasStatus(400);
    getEpisodes(frieren, "jp").assertThat().hasStatus(400);
  }

  @Test
  @DisplayName("FDH-12 케이스 1 — 회차 항목에 통산 번호가 실린다(시즌 1은 1~12)")
  void absoluteNumberOfFirstSeason() {
    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[0].episodes[0].absoluteNumber", number -> number.assertThat().isEqualTo(1))
        .hasPathSatisfying(
            "$.seasons[0].episodes[11].absoluteNumber",
            number -> number.assertThat().isEqualTo(12));
  }

  @Test
  @DisplayName("FDH-12 케이스 2 — 통산 번호는 시즌을 건너 이어진다(시즌 2의 1화 = 13)")
  void absoluteNumberContinuesAcrossSeasons() {
    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[1].episodes[0].episodeNumber", number -> number.assertThat().isEqualTo(1))
        .hasPathSatisfying(
            "$.seasons[1].episodes[0].absoluteNumber", number -> number.assertThat().isEqualTo(13));
  }

  @Test
  @DisplayName("FDH-12 케이스 3 — closed 회차가 빠져도 남은 회차의 통산 번호는 당겨지지 않는다")
  void absoluteNumberKeepsGapOfClosedEpisode() {
    setPublishStatus("episode", history.episodeId(frieren, 1, 5), "closed");

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        // 4화 바로 다음이 6화다 — 5화는 목록에 없다.
        .hasPathSatisfying(
            "$.seasons[0].episodes[3].episodeNumber", number -> number.assertThat().isEqualTo(4))
        .hasPathSatisfying(
            "$.seasons[0].episodes[4].episodeNumber", number -> number.assertThat().isEqualTo(6))
        // 6화의 통산 번호는 6 그대로다 — 생략된 자리(5)는 비어 보인다.
        .hasPathSatisfying(
            "$.seasons[0].episodes[4].absoluteNumber", number -> number.assertThat().isEqualTo(6));
  }

  @Test
  @DisplayName("FDH-12 케이스 4 — 통산 번호는 저장값 그대로다(목록 순서로 다시 세지 않는다)")
  void absoluteNumberIsStoredValue() {
    jdbcTemplate.update(
        "update episode set absolute_number = 100 where id = ?", history.episodeId(frieren, 1, 3));

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[0].episodes[2].episodeNumber", number -> number.assertThat().isEqualTo(3))
        .hasPathSatisfying(
            "$.seasons[0].episodes[2].absoluteNumber",
            number -> number.assertThat().isEqualTo(100));
  }

  @Test
  @DisplayName("ext-chatbot 케이스 1 — 회차 항목에 회차 ID(episode.id)가 실린다")
  void episodeIdOfEachItem() {
    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[0].episodes[0].episodeId",
            id -> assertEpisodeId(id.assertThat(), history.episodeId(frieren, 1, 1)))
        .hasPathSatisfying(
            "$.seasons[0].episodes[11].episodeId",
            id -> assertEpisodeId(id.assertThat(), history.episodeId(frieren, 1, 12)))
        .hasPathSatisfying(
            "$.seasons[1].episodes[4].episodeId",
            id -> assertEpisodeId(id.assertThat(), history.episodeId(frieren, 2, 5)));
  }

  @Test
  @DisplayName("FDH-371 케이스 4 — 시작 번호가 모두 1이면 표시 번호는 시즌 안 번호와 같다")
  void displayNumberEqualsEpisodeNumberByDefault() {
    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[0].episodes[0].displayEpisodeNumber",
            number -> number.assertThat().isEqualTo(1))
        .hasPathSatisfying(
            "$.seasons[1].episodes[11].displayEpisodeNumber",
            number -> number.assertThat().isEqualTo(12));
  }

  @Test
  @DisplayName("FDH-371 케이스 5 — 시즌 2 시작 번호 0이면 S2 1화는 0, 12화는 11이고 시즌 1은 그대로다")
  void displayNumberStartsFromZero() {
    setDisplayStart(frieren, 2, 0);

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[1].episodes[0].episodeNumber", number -> number.assertThat().isEqualTo(1))
        .hasPathSatisfying(
            "$.seasons[1].episodes[0].displayEpisodeNumber",
            number -> number.assertThat().isEqualTo(0))
        .hasPathSatisfying(
            "$.seasons[1].episodes[11].displayEpisodeNumber",
            number -> number.assertThat().isEqualTo(11))
        .hasPathSatisfying(
            "$.seasons[0].episodes[0].displayEpisodeNumber",
            number -> number.assertThat().isEqualTo(1));
  }

  @Test
  @DisplayName("FDH-371 케이스 6 — 시즌 1 시작 번호 5면 S1 1화는 5, 12화는 16이다")
  void displayNumberStartsFromFive() {
    setDisplayStart(frieren, 1, 5);

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[0].episodes[0].displayEpisodeNumber",
            number -> number.assertThat().isEqualTo(5))
        .hasPathSatisfying(
            "$.seasons[0].episodes[11].displayEpisodeNumber",
            number -> number.assertThat().isEqualTo(16));
  }

  @Test
  @DisplayName("FDH-371 케이스 7 — closed 회차가 빠져도 남은 회차의 표시 번호는 당겨지지 않는다")
  void displayNumberKeepsGapOfClosedEpisode() {
    setDisplayStart(frieren, 2, 0);
    setPublishStatus("episode", history.episodeId(frieren, 2, 1), "closed");

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.seasons[1].episodes[0].episodeNumber", number -> number.assertThat().isEqualTo(2))
        .hasPathSatisfying(
            "$.seasons[1].episodes[0].displayEpisodeNumber",
            number -> number.assertThat().isEqualTo(1));
  }

  private void setDisplayStart(long animeId, int seasonNumber, int displayStartNumber) {
    jdbcTemplate.update(
        "update season set display_start_number = ? where anime_id = ? and season_number = ?",
        displayStartNumber,
        animeId,
        seasonNumber);
  }

  /** JSON 숫자는 크기에 따라 Integer·Long으로 읽힌다 — long으로 맞춰 견준다. */
  private static void assertEpisodeId(JsonPathValueAssert actual, long expected) {
    actual.asNumber().extracting(Number::longValue).isEqualTo(expected);
  }

  @Test
  @DisplayName("케이스 71 — 게시 상한 통산 14는 시즌당 12화 축에서 (2, 2)로 실린다")
  void case71() {
    views.putMeta(frieren, 14);

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying(
            "$.publishedCeiling.seasonNumber", season -> season.assertThat().isEqualTo(2))
        .hasPathSatisfying(
            "$.publishedCeiling.episodeNumber", episode -> episode.assertThat().isEqualTo(2))
        // 목록 자체는 상한과 무관하다 — 상한 뒤 회차도 그대로 실린다(모달 폼은 상한을 보지 않는다).
        .hasPathSatisfying(
            "$.seasons[1].episodes.length()",
            episodes -> episodes.assertThat().isEqualTo(EPISODES_PER_SEASON));
  }

  @Test
  @DisplayName("케이스 72 — 게시 이력(메타 아이템)이 없으면 publishedCeiling은 null이고 지표를 남기지 않는다")
  void case72() {
    double before = ceilingUnavailableCount();

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying("$.publishedCeiling", ceiling -> ceiling.assertThat().isNull())
        .hasPathSatisfying("$.seasons.length()", seasons -> seasons.assertThat().isEqualTo(2));

    assertThat(ceilingUnavailableCount()).isEqualTo(before);
  }

  @Test
  @DisplayName("케이스 74 — 상한이 회차 축 밖이면 200·목록 정상·publishedCeiling null이고 지표 reason:axis가 오른다")
  void case74() {
    views.putMeta(frieren, 99); // 축은 통산 24까지뿐
    double before = ceilingUnavailableCount("axis");

    getEpisodes(frieren, "ko")
        .assertThat()
        .hasStatusOk()
        .bodyJson()
        .hasPathSatisfying("$.publishedCeiling", ceiling -> ceiling.assertThat().isNull())
        .hasPathSatisfying("$.seasons.length()", seasons -> seasons.assertThat().isEqualTo(2));

    assertThat(ceilingUnavailableCount("axis")).isEqualTo(before + 1);
  }

  @Test
  @DisplayName("케이스 75 — 404 마스킹이 먼저 나면 상한 조회 결과는 버려진다(상한이 있어도 404)")
  void case75MaskingWins() {
    views.putMeta(frieren, 14);
    setPublishStatus("anime", frieren, "closed");

    getEpisodes(frieren, "ko").assertThat().hasStatus(404);
  }

  private double ceilingUnavailableCount() {
    return meterRegistry.find("yris.guide.ceiling.unavailable").counters().stream()
        .mapToDouble(counter -> counter.count())
        .sum();
  }

  private double ceilingUnavailableCount(String reason) {
    var counter =
        meterRegistry.find("yris.guide.ceiling.unavailable").tag("reason", reason).counter();
    return counter == null ? 0 : counter.count();
  }
}
