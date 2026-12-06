package com.yris.core.progress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.yris.core.support.ReadingHistoryIntegrationTestSupport;
import com.yris.core.support.ReadingHistoryTestData.Event;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 진행도 선언 — 이벤트 누적·파생 현재 값·실존 검증·축 독립 (케이스 1~5, 7, 8).
 *
 * <p>단언이 "행 하나의 값"이 아니라 <b>쌓인 이벤트 + 파생 현재 값</b> 두 겹인 것이 2026-07-25 개정의 핵심이다(ARCH §4) — 덮어쓰기가 없으므로
 * 이력이 남는지와 현재 값이 무엇인지를 따로 확인해야 한다.
 */
class ProgressDeclarationIntegrationTest extends ReadingHistoryIntegrationTestSupport {

  @Nested
  @DisplayName("정상 선언")
  class Declaration {

    @Test
    @DisplayName("케이스 1 — 최초 선언은 서버 시각의 이벤트 1행을 남기고 204를 준다")
    void savesFirstDeclaration() {
      assertThat(declare(frieren, 2, 5)).hasStatus(HttpStatus.NO_CONTENT);

      assertThat(history.progressRows(userId)).hasSize(1);
      Event latest = history.latestProgress(userId, frieren);
      assertThat(latest).extracting(Event::season, Event::episode).containsExactly(2, 5);
      // 시각은 서버가 찍는다 — 클라이언트 시각이 개입하는 경로는 병합뿐이다(§3.3).
      assertThat(latest.createdAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
    }

    @Test
    @DisplayName("케이스 2 — 하향 선언도 이벤트로 쌓이고 파생 현재 진행도가 그 회차로 내려간다")
    void appliesLowerEpisode() {
      declare(frieren, 2, 5);
      tick();

      assertThat(declare(frieren, 1, 3)).hasStatus(HttpStatus.NO_CONTENT);

      // 앞선 선언이 사라지지 않는다 — 두 이벤트가 모두 남고 바뀌는 것은 파생 현재 값뿐이다(D-31 · append-only).
      assertThat(history.progressRows(userId)).hasSize(2);
      assertThat(history.latestProgress(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(1, 3);
    }

    @Test
    @DisplayName("케이스 3 — 같은 회차를 연달아 선언하면 이벤트가 누적되고 파생 현재 값은 그대로다")
    void accumulatesEventsForSameEpisode() {
      declare(frieren, 2, 5);
      tick();
      declare(frieren, 2, 5);
      tick();
      declare(frieren, 2, 5);

      // 같은 회차라도 시각이 다르면 서로 다른 이벤트다 — 유니크 (user, episode, created_at)에 걸리지 않는다.
      // tick()으로 시각을 벌리는 이유가 이것이다(같은 시각이면 유니크가 흡수해 행이 덜 쌓인다 — §6 D-9).
      assertThat(history.progressRows(userId)).hasSize(3);
      assertThat(history.latestProgress(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(2, 5);
    }
  }

  @Nested
  @DisplayName("실존 검증")
  class ExistenceCheck {

    @Test
    @DisplayName("케이스 4 — 작품 축에 없는 작품이면 404 anime-not-found로 거부한다")
    void rejectsUnknownAnime() {
      MvcTestResult result = declare(history.unknownAnimeId(), 1, 1);

      assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("anime-not-found");
      assertThat(history.progressRows(userId)).isEmpty();
    }

    @Test
    @DisplayName("케이스 5 — 그 작품에 없는 회차면 422 episode-not-found로 거부하고 이벤트를 남기지 않는다")
    void rejectsUnknownEpisode() {
      declare(frieren, 1, 1);

      MvcTestResult result = declare(frieren, SEASONS + 7, EPISODES_PER_SEASON + 99);

      assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
      assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("episode-not-found");
      // 거부된 선언은 이력에도 남지 않는다 — 행이 늘지 않고 파생 현재 값도 그대로다.
      assertThat(history.progressRows(userId)).hasSize(1);
      assertThat(history.latestProgress(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(1, 1);
    }
  }

  @Nested
  @DisplayName("인증")
  class Authentication {

    @Test
    @DisplayName("케이스 7 — 탈퇴 계정의 잔여 AT는 401 unauthenticated로 막힌다")
    void rejectsWithdrawnAccount() {
      data.withdraw(userId);

      // 토큰 자체는 아직 서명·만료가 유효하다 — 공통 경로의 활성 검사가 막는 것이 요점이다(ARCH §6 D-1).
      assertThat(declare(frieren, 1, 1))
          .hasStatus(HttpStatus.UNAUTHORIZED)
          .bodyJson()
          .extractingPath("$.type")
          .isEqualTo("unauthenticated");
    }
  }

  @Nested
  @DisplayName("축 독립")
  class AxisIndependence {

    @Test
    @DisplayName("케이스 8 — 선언은 최근 조회 축의 행 수도 값도 건드리지 않는다")
    void doesNotTouchRecentView() {
      Instant viewedAt = Instant.parse("2026-07-20T00:00:00Z");
      history.recentViewEvent(userId, frieren, 2, 5, viewedAt);

      declare(frieren, 1, 1);

      // 행이 하나 더 생기지도, 기존 행의 시각이 다시 찍히지도 않아야 한다 — 값이 같아도 다시 쓰였다면 축 독립이 깨진 것이다(SC-3).
      assertThat(history.recentViewRows(userId))
          .containsExactly(new Event(frieren, 2, 5, viewedAt));
    }
  }
}
