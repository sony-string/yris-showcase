package com.yris.admin.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.dashboard.dto.interdomain.query.AnimeListQuery;
import com.yris.admin.dashboard.dto.interdomain.result.AnimeWorkspacePageResult;
import com.yris.admin.dashboard.service.DashboardService;
import com.yris.admin.job.GuideGenJobFixtures;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 작품 목록 조회를 <strong>실제 계약 뷰 위에서</strong> 돌린다.
 *
 * <p>정렬·페이징·행 값이 전부 뷰 넷의 조인과 산출에 얹혀 있어 목으로는 확인되지 않는다. 픽스처를 raw 테이블에 직접 넣는 것은 운영에서 불가능한 경로이고, 잡
 * 진행·작품 메타·검수 작업대에는 대응하는 쓰기 계약이 아예 없다.
 *
 * <p>정렬 케이스의 표시명을 ASCII로 두는 것은 의도다. 정렬 기준을 검사하는 자리에서 <strong>DB 콜레이션</strong>까지 변수로 끌어들이면, 실패했을 때
 * «정렬식이 틀렸나 로케일이 다른가»를 가릴 수 없다.
 */
@PostgresSpringBootTest
class AnimeWorkspaceListIT {

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  private static final int PAGE_SIZE = 10;

  @Autowired private DashboardService dashboardService;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @BeforeEach
  @AfterEach
  void clearFixtures() {
    DashboardFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("정렬")
  class Ordering {

    /** 대시보드의 첫 질문이 «방금 뭐가 돌았나»라 최근 발주가 맨 위다. */
    @Test
    @DisplayName("최근 발주 시각이 늦은 작품이 앞에 온다")
    void putsMostRecentlyLaunchedAnimeFirst() {
      launched(1L, "alpha", 1);
      launched(2L, "bravo", 3);
      launched(3L, "charlie", 2);

      assertThat(animeIds(firstPage())).containsExactly(2L, 3L, 1L);
    }

    /** 실행 이력이 없는 작품은 최근순으로 줄 세울 축이 없어 이름으로 갈린다. */
    @Test
    @DisplayName("실행 이력이 없는 작품은 뒤 무리에서 이름순이다")
    void movesAnimeWithoutHistoryToTheBackInNameOrder() {
      DashboardFixtures.registerWithTitle(guideGen(), 3L, "zulu");
      GuideGenJobFixtures.insertJobAt(guideGen(), 3L, "succeeded", 1, 3, 3, BASE_TIME);
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "bravo");
      DashboardFixtures.registerWithTitle(guideGen(), 2L, "alpha");

      List<AnimeWorkspacePageResult.Row> rows = firstPage().items();

      assertThat(rows)
          .extracting(AnimeWorkspacePageResult.Row::displayTitle)
          .containsExactly("zulu", "alpha", "bravo");
      assertThat(rows.getFirst().latestJobStatus()).isEqualTo("succeeded");
    }

    /** 동률 순서가 정해져야 페이지를 넘길 때 행이 중복되거나 빠지지 않는다. */
    @Test
    @DisplayName("표시명이 같으면 작품 식별자 오름차순이다")
    void breaksNameTiesByIdentifier() {
      DashboardFixtures.registerWithTitle(guideGen(), 7L, "same");
      DashboardFixtures.registerWithTitle(guideGen(), 3L, "same");

      assertThat(animeIds(firstPage())).containsExactly(3L, 7L);
    }
  }

  @Nested
  @DisplayName("페이징")
  class Paging {

    @Test
    @DisplayName("마지막 페이지는 남은 행만 담고 전체 건수는 그대로다")
    void fillsTheLastPageWithWhatRemains() {
      for (int index = 0; index < 17; index++) {
        DashboardFixtures.registerWithTitle(guideGen(), index + 1L, "anime-%02d".formatted(index));
      }

      AnimeWorkspacePageResult page = page(2);

      assertThat(page.items()).hasSize(7);
      assertThat(page.totalCount()).isEqualTo(17);
      assertThat(page.page()).isEqualTo(2);
      assertThat(page.size()).isEqualTo(PAGE_SIZE);
    }

    /** 범위 밖 페이지는 오류가 아니다 — 화면이 함께 오는 전체 건수로 번호를 다시 그린다. */
    @Test
    @DisplayName("범위 밖 페이지는 빈 목록과 실제 전체 건수를 낸다")
    void answersOutOfRangePageWithEmptyItems() {
      DashboardFixtures.insertSevenAnimeComposition(guideGen());

      AnimeWorkspacePageResult page = page(5);

      assertThat(page.items()).isEmpty();
      assertThat(page.totalCount()).isEqualTo(7);
    }
  }

  @Nested
  @DisplayName("행 값")
  class RowValues {

    /** 폴백 사슬의 끝이 식별자 문자열이라 이름이 빈 행이 나오지 않는다. */
    @Test
    @DisplayName("표시명은 확보된 축을 순서대로 고르고 넷 다 없으면 식별자로 접힌다")
    void fallsBackThroughTitleAxes() {
      GuideGenJobFixtures.registerAnime(guideGen(), 1L);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 1L, "  ", "Romaji", "English", "Native");
      GuideGenJobFixtures.registerAnime(guideGen(), 2L);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 2L, null, null, "English", "Native");
      GuideGenJobFixtures.registerAnime(guideGen(), 3L);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 3L, null, null, null, "Native");
      GuideGenJobFixtures.registerAnime(guideGen(), 4L);

      assertThat(byAnimeId(1L).displayTitle()).as("빈 한국어 제목은 미확보다").isEqualTo("Romaji");
      assertThat(byAnimeId(2L).displayTitle()).isEqualTo("English");
      assertThat(byAnimeId(3L).displayTitle()).isEqualTo("Native");
      assertThat(byAnimeId(4L).displayTitle()).as("메타 행이 아예 없어도 빈 이름은 나오지 않는다").isEqualTo("4");
    }

    /** «한 번도 안 돌린 작품»과 «돌렸는데 아무것도 못 만든 작품»이 같아 보이면 안 된다. */
    @Test
    @DisplayName("실행 이력이 없는 작품은 상태·구간이 비고 이력 건수가 0이다")
    void reportsAbsentHistoryAsNulls() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");

      AnimeWorkspacePageResult.Row row = byAnimeId(1L);

      assertThat(row.latestJobStatus()).isNull();
      assertThat(row.requestedRange()).isNull();
      assertThat(row.jobCount()).isZero();
      assertThat(row.withdrawn()).isFalse();
    }

    @Test
    @DisplayName("이력이 있으면 최근 상태·누적 요청 구간·이력 건수가 실린다")
    void carriesJobHistory() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      GuideGenJobFixtures.insertJobAt(guideGen(), 1L, "succeeded", 1, 6, 6, BASE_TIME);
      GuideGenJobFixtures.insertJobAt(
          guideGen(), 1L, "failed", 7, 12, null, BASE_TIME.plusHours(1));

      AnimeWorkspacePageResult.Row row = byAnimeId(1L);

      assertThat(row.latestJobStatus()).isEqualTo("failed");
      assertThat(row.jobCount()).isEqualTo(2);
      assertThat(row.requestedRange()).isEqualTo(new AnimeWorkspacePageResult.EpisodeRange(1, 12));
    }

    /** 행마다 자기 작품 합이어야 타일과 합이 맞는다. */
    @Test
    @DisplayName("검수 대기 수는 행마다 그 작품의 합이고 철회 표시가 함께 실린다")
    void countsPendingReviewViewsPerAnime() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertPendingViews(guideGen(), 1L, 4);
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 1, "en", "timeline", DashboardFixtures.APPROVED);
      DashboardFixtures.registerWithTitle(guideGen(), 2L, "bravo");
      DashboardFixtures.insertPendingViews(guideGen(), 2L, 1);
      GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), 3L);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 3L, "charlie", null, null, null);

      assertThat(byAnimeId(1L).pendingReviewViewCount()).as("승인된 뷰는 대기가 아니다").isEqualTo(4);
      assertThat(byAnimeId(2L).pendingReviewViewCount()).isEqualTo(1);
      assertThat(byAnimeId(3L).pendingReviewViewCount()).isZero();
      assertThat(byAnimeId(3L).withdrawn()).isTrue();
    }
  }

  @Nested
  @DisplayName("회차 수 (SPEC-FDH-338)")
  class EpisodeCounts {

    @Test
    @DisplayName("시즌마다 등록·생성·게시를 센다 — 수집 전 회차도 등록이다")
    void countsPerSeason() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertSeasonAxis(guideGen(), 1L, 1, 1, 3, 3);
      DashboardFixtures.insertSeasonAxis(guideGen(), 1L, 2, 4, 2, 0);
      for (int ordinal = 1; ordinal <= 3; ordinal++) {
        DashboardFixtures.insertReviewView(
            guideGen(), 1L, ordinal, "ko", "episode-summary", DashboardFixtures.PUBLISHED);
      }
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 4, "ko", "episode-summary", DashboardFixtures.DRAFT);

      assertThat(byAnimeId(1L).episodeSeasons())
          .containsExactly(
              new AnimeWorkspacePageResult.EpisodeSeason(1, 3, 3, 3, 0),
              new AnimeWorkspacePageResult.EpisodeSeason(2, 2, 1, 0, 0));
    }

    @Test
    @DisplayName("한 회차의 언어·블록 여러 뷰는 회차 하나로 센다")
    void countsEpisodeOnceAcrossViews() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertSeasonAxis(guideGen(), 1L, 1, 1, 1, 1);
      for (String lang : List.of("ko", "en")) {
        for (String block : List.of("timeline", "episode-summary", "character-graph")) {
          DashboardFixtures.insertReviewView(
              guideGen(), 1L, 1, lang, block, DashboardFixtures.PUBLISHED);
        }
      }

      assertThat(byAnimeId(1L).episodeSeasons())
          .containsExactly(new AnimeWorkspacePageResult.EpisodeSeason(1, 1, 1, 1, 0));
    }

    /** 회차별 요약이 없으면 다른 블록이 있어도 아직 생성된 회차가 아니다. */
    @Test
    @DisplayName("회차별 요약 활성 판이 없는 회차는 생성으로 세지 않는다")
    void requiresEpisodeSummaryForGenerated() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertSeasonAxis(guideGen(), 1L, 1, 1, 2, 2);
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 1, "ko", "episode-summary", DashboardFixtures.DRAFT);
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 2, "ko", "timeline", DashboardFixtures.DRAFT);

      assertThat(byAnimeId(1L).episodeSeasons())
          .containsExactly(new AnimeWorkspacePageResult.EpisodeSeason(1, 2, 1, 0, 0));
    }

    /** 게시는 지금 나가 있는지를 센다 — 활성 판이 새 초안이어도 지난 판이 게시 중이면 게시다. */
    @Test
    @DisplayName("활성 판이 초안이어도 지난 판이 게시 중이면 게시로 센다")
    void countsPublishedOlderVersion() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertSeasonAxis(guideGen(), 1L, 1, 1, 1, 1);
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 1, "ko", "episode-summary", DashboardFixtures.PUBLISHED);
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 1, "ko", "episode-summary", DashboardFixtures.DRAFT);

      assertThat(byAnimeId(1L).episodeSeasons())
          .containsExactly(new AnimeWorkspacePageResult.EpisodeSeason(1, 1, 1, 1, 0));
    }

    @Test
    @DisplayName("숨긴 채인 뷰가 있는 회차는 숨김이고, 다시 게시한 뷰는 숨김이 아니다")
    void countsHiddenOnlyWhileNotRepublished() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertSeasonAxis(guideGen(), 1L, 1, 1, 3, 3);
      // 1화: 모두 숨김
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 1, "ko", "episode-summary", DashboardFixtures.HIDDEN);
      // 2화: 숨긴 뒤 새 판으로 다시 게시
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 2, "ko", "episode-summary", DashboardFixtures.HIDDEN);
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 2, "ko", "episode-summary", DashboardFixtures.PUBLISHED);
      // 3화: 블록 하나는 게시 중, 다른 블록은 숨김
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 3, "ko", "timeline", DashboardFixtures.PUBLISHED);
      DashboardFixtures.insertReviewView(
          guideGen(), 1L, 3, "ko", "episode-summary", DashboardFixtures.HIDDEN);

      assertThat(byAnimeId(1L).episodeSeasons())
          .containsExactly(new AnimeWorkspacePageResult.EpisodeSeason(1, 3, 3, 2, 2));
    }

    @Test
    @DisplayName("회차 축이 없는 작품은 빈 목록이고, 철회 작품도 그대로 센다")
    void handlesMissingAxisAndWithdrawnAnime() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), 2L);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 2L, "bravo", null, null, null);
      DashboardFixtures.insertSeasonAxis(guideGen(), 2L, 1, 1, 2, 2);

      assertThat(byAnimeId(1L).episodeSeasons()).isEmpty();
      assertThat(byAnimeId(2L).episodeSeasons())
          .containsExactly(new AnimeWorkspacePageResult.EpisodeSeason(1, 2, 0, 0, 0));
    }
  }

  @Nested
  @DisplayName("마지막 검수 (SPEC-FDH-338)")
  class LastReview {

    @Test
    @DisplayName("파이프라인 전이를 건너뛰고 가장 최근 사람 전이를 싣는다")
    void picksLatestHumanTransition() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertTransition(guideGen(), 1L, "pipeline", BASE_TIME.plusHours(10));
      DashboardFixtures.insertTransition(guideGen(), 1L, "김민우", BASE_TIME.plusHours(11));
      DashboardFixtures.insertTransition(guideGen(), 1L, "pipeline", BASE_TIME.plusHours(12));

      assertThat(byAnimeId(1L).lastReview())
          .isEqualTo(
              new AnimeWorkspacePageResult.LastReview("김민우", BASE_TIME.plusHours(11).toInstant()));
    }

    /** 한 트랜잭션에서 난 전이는 시각이 같아 선후를 전이 번호만 말한다. */
    @Test
    @DisplayName("같은 시각이면 전이 번호가 큰 쪽이다")
    void breaksTimeTiesByTransitionId() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertTransition(guideGen(), 1L, "김민우", BASE_TIME);
      DashboardFixtures.insertTransition(guideGen(), 1L, "정소연", BASE_TIME);

      assertThat(byAnimeId(1L).lastReview().actorName()).isEqualTo("정소연");
    }

    @Test
    @DisplayName("사람 전이가 없으면 비어 있다")
    void isAbsentWithoutHumanTransition() {
      DashboardFixtures.registerWithTitle(guideGen(), 1L, "alpha");
      DashboardFixtures.insertTransition(guideGen(), 1L, "pipeline", BASE_TIME);
      DashboardFixtures.registerWithTitle(guideGen(), 2L, "bravo");

      assertThat(byAnimeId(1L).lastReview()).isNull();
      assertThat(byAnimeId(2L).lastReview()).isNull();
    }
  }

  /**
   * 타일과 목록이 같은 산식을 쓰는지 <strong>합으로</strong> 확인한다.
   *
   * <p>두 조회가 각자 집계를 들면 조건이 한 글자만 갈려도 합이 어긋나고, 그 어긋남은 화면에서 «숫자가 안 맞는다»로만 보인다. 전 페이지를 실제로 넘겨 세는 것은
   * 페이징이 행을 빠뜨리거나 겹치는 경우까지 같은 단언에 걸리게 하려는 것이다.
   */
  @Test
  @DisplayName("전 페이지 행의 검수 대기 합이 요약 타일 값과 같다")
  void keepsTileAndRowsInAgreement() {
    DashboardFixtures.insertSevenAnimeComposition(guideGen());

    List<AnimeWorkspacePageResult.Row> everyRow = new ArrayList<>();
    long totalCount = page(1).totalCount();
    for (int pageNumber = 1; (long) (pageNumber - 1) * PAGE_SIZE < totalCount; pageNumber++) {
      everyRow.addAll(page(pageNumber).items());
    }

    assertThat(everyRow).as("전 페이지를 합치면 등록 작품 전량이다").hasSize((int) totalCount);
    assertThat(
            everyRow.stream().mapToLong(AnimeWorkspacePageResult.Row::pendingReviewViewCount).sum())
        .isEqualTo(dashboardService.summary().pendingReviewViewCount());
  }

  private void launched(long animeId, String titleKo, int hourOffset) {
    DashboardFixtures.registerWithTitle(guideGen(), animeId, titleKo);
    GuideGenJobFixtures.insertJobAt(
        guideGen(), animeId, "succeeded", 1, 3, 3, BASE_TIME.plusHours(hourOffset));
  }

  private AnimeWorkspacePageResult firstPage() {
    return page(1);
  }

  private AnimeWorkspacePageResult page(int pageNumber) {
    return dashboardService.listAnime(new AnimeListQuery(String.valueOf(pageNumber), null));
  }

  private AnimeWorkspacePageResult.Row byAnimeId(long animeId) {
    return firstPage().items().stream()
        .filter(row -> row.animeId() == animeId)
        .findFirst()
        .orElseThrow();
  }

  private static List<Long> animeIds(AnimeWorkspacePageResult page) {
    return page.items().stream().map(AnimeWorkspacePageResult.Row::animeId).toList();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
