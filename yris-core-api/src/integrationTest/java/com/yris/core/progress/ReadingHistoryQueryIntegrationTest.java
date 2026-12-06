package com.yris.core.progress;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.ReadingHistoryIntegrationTestSupport;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 이어보기 입력 조회 — 전량 반환·파생 현재 값·착지 폴백·2그룹 정렬 (케이스 14~16 · §6 D-8).
 *
 * <p>응답의 축 값은 저장된 "현재 값"이 아니라 <b>작품별 최신 이벤트에서 파생</b>한 값이다(ARCH §4) — 그래서 한 작품에 이벤트가 여러 건 쌓인 상태를 만들어
 * 파생이 실제로 도는지까지 본다.
 */
class ReadingHistoryQueryIntegrationTest extends ReadingHistoryIntegrationTestSupport {

  private static final Instant T1 = Instant.parse("2026-07-20T00:00:00Z");
  private static final Instant T2 = Instant.parse("2026-07-21T00:00:00Z");
  private static final Instant T3 = Instant.parse("2026-07-22T00:00:00Z");
  private static final Instant T4 = Instant.parse("2026-07-23T00:00:00Z");

  @Nested
  @DisplayName("전량 반환")
  class FullList {

    @Test
    @DisplayName("케이스 14 — 두 축이 섞인 작품을 페이지네이션 없이 모두 준다")
    void returnsEveryAnime() {
      long shirobako = history.anime("시로바코", 1, 12);
      history.progressEvent(userId, frieren, 1, 3, T1);
      history.recentViewEvent(userId, konosuba, 2, 5, T2);
      history.progressEvent(userId, shirobako, 1, 1, T1);

      MvcTestResult result = readingHistory();

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(3);
      // 페이지 메타가 없는 것이 계약이다 — 전량 반환이라 커서·총계를 두지 않는다(§6 D-8).
      assertThat(result).bodyJson().extractingPath("$").asMap().containsOnlyKeys("items");
    }

    @Test
    @DisplayName("케이스 14 — 축 값과 updatedAt은 그 축 최신 이벤트에서 파생한다")
    void derivesAxisValueFromLatestEvent() {
      // 같은 작품에 진행도 이벤트 3건 — 순서대로 쌓인 이력이고, 응답에 나올 값은 마지막 것뿐이다.
      history.progressEvent(userId, frieren, 1, 3, T1);
      history.progressEvent(userId, frieren, 2, 9, T2);
      history.progressEvent(userId, frieren, 2, 7, T3);

      MvcTestResult result = readingHistory();

      assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(1);
      assertThat(result).bodyJson().extractingPath("$.items[0].progress.season").isEqualTo(2);
      assertThat(result).bodyJson().extractingPath("$.items[0].progress.episode").isEqualTo(7);
      // updatedAt = 그 축 최신 이벤트의 created_at이다(§3.2).
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[0].progress.updatedAt")
          .isEqualTo("2026-07-22T00:00:00Z");
    }

    @Test
    @DisplayName("케이스 14 — 제목은 두 언어를 함께 준다")
    void includesBothTitles() {
      history.recentViewEvent(userId, frieren, 2, 5, T2);

      MvcTestResult result = readingHistory();

      assertThat(result).bodyJson().extractingPath("$.items[0].title.ko").isEqualTo("장송의 프리렌");
      assertThat(result).bodyJson().extractingPath("$.items[0].title.en").isEqualTo("장송의 프리렌-en");
    }
  }

  @Nested
  @DisplayName("착지 폴백")
  class LandingFallback {

    @Test
    @DisplayName("케이스 15 — 최근 조회가 있으면 그대로, 없으면 진행도로 착지한다")
    void fallsBackToProgress() {
      history.recentViewEvent(userId, frieren, 2, 5, T2);
      history.progressEvent(userId, frieren, 1, 3, T1);
      history.progressEvent(userId, konosuba, 1, 2, T1);

      MvcTestResult result = readingHistory();

      // 작품 A는 최근 조회 그대로, 작품 B는 진행도 폴백(US-4.5 · D-40).
      assertThat(result).bodyJson().extractingPath("$.items[0].animeId").isEqualTo((int) frieren);
      assertThat(result).bodyJson().extractingPath("$.items[0].landing.season").isEqualTo(2);
      assertThat(result).bodyJson().extractingPath("$.items[0].landing.episode").isEqualTo(5);
      assertThat(result).bodyJson().extractingPath("$.items[1].landing.season").isEqualTo(1);
      assertThat(result).bodyJson().extractingPath("$.items[1].landing.episode").isEqualTo(2);
      assertThat(result).bodyJson().extractingPath("$.items[1].recentView").isNull();
    }
  }

  @Nested
  @DisplayName("2그룹 정렬")
  class TwoGroupOrder {

    @Test
    @DisplayName("케이스 16 — 최근 조회한 작품이 앞서고, 선언만 한 작품은 뒤로 간다")
    void viewedComeBeforeDeclaredOnly() {
      long shirobako = history.anime("시로바코", 1, 12);
      long violet = history.anime("바이올렛 에버가든", 1, 12);
      // 선언만 한 작품 쪽 시각을 더 최신으로 둔다 — 단일 COALESCE 정렬이면 이 둘이 앞으로 나와 결과가 달라진다(§6 D-8).
      history.recentViewEvent(userId, frieren, 1, 1, T1);
      history.recentViewEvent(userId, konosuba, 1, 1, T2);
      history.progressEvent(userId, shirobako, 1, 1, T3);
      history.progressEvent(userId, violet, 1, 1, T4);

      MvcTestResult result = readingHistory();

      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[*].animeId")
          .asArray()
          .containsExactly((int) konosuba, (int) frieren, (int) violet, (int) shirobako);
    }
  }

  @Nested
  @DisplayName("빈 상태")
  class Empty {

    @Test
    @DisplayName("두 축이 모두 없으면 빈 목록과 200이다")
    void returnsEmptyList() {
      assertThat(readingHistory())
          .hasStatusOk()
          .bodyJson()
          .extractingPath("$.items")
          .asArray()
          .isEmpty();
    }
  }
}
