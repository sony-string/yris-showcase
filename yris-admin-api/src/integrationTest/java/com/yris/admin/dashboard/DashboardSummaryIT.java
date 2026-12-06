package com.yris.admin.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.dashboard.dto.interdomain.result.DashboardSummaryResult;
import com.yris.admin.dashboard.service.DashboardService;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 요약 타일 4수치를 <strong>실제 계약 뷰 위에서</strong> 센다.
 *
 * <p>네 값이 전부 여러 뷰의 조인·필터·집계에 얹혀 있어 목으로는 아무것도 확인되지 않는다. 특히 «최근 실행이 실패인가»는 작품의 잡 이력 중 마지막 하나를 골라내는
 * 판정이라, 잡을 한 건만 넣어서는 그 고르기가 도는지조차 알 수 없다.
 */
@PostgresSpringBootTest
class DashboardSummaryIT {

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  @Autowired private DashboardService dashboardService;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  @AfterEach
  void clearFixtures() {
    DashboardFixtures.clear(guideGen());
  }

  @Test
  @DisplayName("7작품 구성에서 작품 7 · 실행 중 1 · 실패 1 · 검수 대기 80을 낸다")
  void countsTheSevenAnimeComposition() {
    DashboardFixtures.insertSevenAnimeComposition(guideGen());

    DashboardSummaryResult summary = dashboardService.summary();

    assertThat(summary.animeCount()).as("철회 작품도 모수다").isEqualTo(7);
    assertThat(summary.runningAnimeCount()).isEqualTo(1);
    assertThat(summary.failedAnimeCount()).as("성공 뒤에 실패가 온 작품 하나다").isEqualTo(1);
    assertThat(summary.pendingReviewViewCount())
        .as("승인·게시된 뷰는 대기가 아니다")
        .isEqualTo(DashboardFixtures.PENDING_REVIEW_TOTAL);
  }

  /** 0건은 오류가 아니다 — 화면이 이 응답으로 시작 안내를 그린다. */
  @Test
  @DisplayName("등록 작품이 없으면 네 수치가 전부 0이다")
  void answersWithZerosWhenNothingIsRegistered() {
    DashboardSummaryResult summary = dashboardService.summary();

    assertThat(summary.animeCount()).isZero();
    assertThat(summary.runningAnimeCount()).isZero();
    assertThat(summary.failedAnimeCount()).isZero();
    assertThat(summary.pendingReviewViewCount()).isZero();
  }

  /**
   * 철회 작품에서 돌던 잡과 남은 검수 대기가 어느 타일에도 안 잡히면 눈에서 사라진다.
   *
   * <p>철회는 새 생성을 막는 표시일 뿐이라 이미 벌어진 일은 그대로 남는다 — 네 수치 전부에 같게 적용된다.
   */
  @Test
  @DisplayName("철회 작품의 활성 잡·실패·검수 대기가 네 수치에 그대로 든다")
  void countsWithdrawnAnimeInEveryTile() {
    GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), 41L);
    GuideGenJobFixtures.insertJobAt(guideGen(), 41L, "queued", 1, 5, null, BASE_TIME);
    DashboardFixtures.insertPendingViews(guideGen(), 41L, 2);

    GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), 42L);
    GuideGenJobFixtures.insertJobAt(guideGen(), 42L, "failed", 1, 5, null, BASE_TIME);
    DashboardFixtures.insertPendingViews(guideGen(), 42L, 3);

    DashboardSummaryResult summary = dashboardService.summary();

    assertThat(summary.animeCount()).isEqualTo(2);
    assertThat(summary.runningAnimeCount()).isEqualTo(1);
    assertThat(summary.failedAnimeCount()).isEqualTo(1);
    assertThat(summary.pendingReviewViewCount()).isEqualTo(5);
  }

  /**
   * 대기 수는 판 목록 표면에서 세는데, 그 표면은 지나간 판까지 싣는다.
   *
   * <p>뷰 하나에 판을 둘씩 쌓아 «옛 판은 대기·새 판은 승인»과 «옛 판은 승인·새 판은 대기»를 함께 만든다. 활성 판 조건이 빠지면 앞쪽이 대기로 새어 들어 2가
   * 나온다.
   */
  @Test
  @DisplayName("지나간 판의 대기 상태는 세지 않고 활성 판만 센다")
  void countsOnlyTheActiveVersionOfEachView() {
    GuideGenJobFixtures.registerAnime(guideGen(), 51L);
    DashboardFixtures.insertReviewView(
        guideGen(), 51L, 1, "en", "episode-summary", DashboardFixtures.DRAFT);
    DashboardFixtures.insertReviewView(
        guideGen(), 51L, 1, "en", "episode-summary", DashboardFixtures.APPROVED);
    DashboardFixtures.insertReviewView(
        guideGen(), 51L, 1, "ko", "episode-summary", DashboardFixtures.APPROVED);
    DashboardFixtures.insertReviewView(
        guideGen(), 51L, 1, "ko", "episode-summary", DashboardFixtures.VALIDATED);

    DashboardSummaryResult summary = dashboardService.summary();

    assertThat(summary.pendingReviewViewCount()).isEqualTo(1);
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
