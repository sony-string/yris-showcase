package com.yris.core.progress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.within;

import com.yris.core.progress.dto.interdomain.command.RecentViewRecordCommand;
import com.yris.core.progress.service.RecentViewService;
import com.yris.core.support.ReadingHistoryIntegrationTestSupport;
import com.yris.core.support.ReadingHistoryTestData.Event;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 최근 조회 내부 훅 — 외부 API가 아니라 interdomain 연산이다(ARCH §5 · §6 D-7).
 *
 * <p>호출자(가이드 콘텐츠 조회)는 아직 미착수라 여기서는 <b>피호출자를 직접</b> 부른다 — 이 슬라이스가 완결하는 것이 그 계약이기 때문이다(ARCH §11). 케이스
 * 9~13.
 */
class RecentViewHookIntegrationTest extends ReadingHistoryIntegrationTestSupport {

  @Autowired private RecentViewService recentViewService;

  @AfterEach
  void repair() {
    history.repairRecentViewWrite();
  }

  @Nested
  @DisplayName("기록")
  class Recording {

    @Test
    @DisplayName("케이스 9 — 조회 성립 시점의 회차로 서버 시각 이벤트를 남긴다")
    void recordsViewedEpisode() {
      recentViewService.record(
          new RecentViewRecordCommand(userId, history.episodeId(frieren, 2, 5)));

      assertThat(history.recentViewRows(userId)).hasSize(1);
      Event latest = history.latestRecentView(userId, frieren);
      assertThat(latest).extracting(Event::season, Event::episode).containsExactly(2, 5);
      // 시각은 인자가 아니라 기록 시점의 서버 시각이다(§3.3).
      assertThat(latest.createdAt()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
    }

    @Test
    @DisplayName("케이스 10 — 다시 조회하면 이벤트가 쌓이고 파생 최근 조회가 그 회차가 된다")
    void derivesLatestView() {
      recentViewService.record(
          new RecentViewRecordCommand(userId, history.episodeId(frieren, 2, 5)));
      tick();

      recentViewService.record(
          new RecentViewRecordCommand(userId, history.episodeId(frieren, 1, 1)));

      // 낮은 회차로도 현재 값이 내려간다 — "가장 최근에 조회한 회차"라는 정의상 의도된 동작이다(US-4.2).
      assertThat(history.recentViewRows(userId)).hasSize(2);
      assertThat(history.latestRecentView(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(1, 1);
    }
  }

  @Nested
  @DisplayName("축 독립")
  class AxisIndependence {

    @Test
    @DisplayName("케이스 11 — 훅은 진행도 축을 건드리지 않고, 두 축 사이에 대소 제약도 없다")
    void doesNotTouchProgress() {
      Instant declaredAt = Instant.parse("2026-07-20T00:00:00Z");
      history.progressEvent(userId, frieren, 1, 3, declaredAt);

      recentViewService.record(
          new RecentViewRecordCommand(userId, history.episodeId(frieren, 2, 5)));

      // 행 수·값·시각 전부 그대로여야 한다 — 같은 값으로 다시 쓰였어도 축 독립이 깨진 것이다(SC-3).
      assertThat(history.progressRows(userId))
          .containsExactly(new Event(frieren, 1, 3, declaredAt));
      // 최근 조회(S2·5화)가 진행도(S1·3화)보다 앞서도 정상이다(D-40).
      assertThat(history.latestRecentView(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(2, 5);
    }
  }

  @Nested
  @DisplayName("best-effort")
  class BestEffort {

    @Test
    @DisplayName("케이스 12 — 기록이 실패해도 호출자에게 예외가 가지 않는다")
    void swallowsWriteFailure() {
      history.breakRecentViewWrite();

      assertThatCode(
              () ->
                  recentViewService.record(
                      new RecentViewRecordCommand(userId, history.episodeId(frieren, 1, 1))))
          .doesNotThrowAnyException();
      assertThat(history.recentViewRows(userId)).isEmpty();
    }

    @Test
    @DisplayName("케이스 13 — 실존을 재검증하지 않으며, 무효 id의 쓰기 실패도 조회 경로로 새지 않는다")
    void doesNotValidateExistence() {
      // 조회가 200으로 성립한 회차의 해석 완료 id를 받으므로 재해석·사전 검증이 없다(§6 D-7 — 2026-07-30 정렬).
      // 무효 id는 FK 위반이 REQUIRES_NEW 트랜잭션 안에서 터지고 best-effort로 흡수된다.
      assertThatCode(
              () -> recentViewService.record(new RecentViewRecordCommand(userId, 999_999_999L)))
          .doesNotThrowAnyException();
      assertThat(history.recentViewRows(userId)).isEmpty();
    }
  }
}
