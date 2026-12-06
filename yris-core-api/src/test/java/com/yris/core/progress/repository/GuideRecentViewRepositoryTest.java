package com.yris.core.progress.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.core.progress.ReadingHistoryFixtures;
import com.yris.core.progress.entity.GuideRecentView;
import com.yris.core.testsupport.PostgresDataJpaTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 최근 조회 축의 누적 이벤트 저장과 파생 조회 (케이스 34 · §6 D-8·D-9).
 *
 * <p>규약은 진행도 축과 같지만 <b>테이블도 테스트도 따로</b> 둔다 — 그 분리가 축 독립(D-40 · FR-8)의 코드 경계이고, 한쪽 축의 회귀가 다른 축 테스트에
 * 숨지 않게 한다.
 */
@PostgresDataJpaTest
class GuideRecentViewRepositoryTest {

  private static final Instant T1 = Instant.parse("2026-07-20T00:00:00Z");
  private static final Instant T2 = Instant.parse("2026-07-21T00:00:00Z");
  private static final Instant T3 = Instant.parse("2026-07-22T00:00:00Z");

  @Autowired private GuideRecentViewRepository guideRecentViewRepository;
  @Autowired private TestEntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  private ReadingHistoryFixtures fixtures;
  private long userId;
  private long animeId;
  private long otherAnimeId;

  @BeforeEach
  void setUp() {
    fixtures = new ReadingHistoryFixtures(jdbcTemplate);
    userId = fixtures.user();
    animeId = fixtures.anime("프리렌", 2, 5);
    otherAnimeId = fixtures.anime("다른작품", 1, 3);
  }

  @Nested
  @DisplayName("이벤트 누적")
  class Accumulation {

    @Test
    @DisplayName("같은 회차를 세 번 조회하면 행이 세 개 쌓인다")
    void appendsRowPerView() {
      long episodeId = episodeId(2, 5);
      append(episodeId, T1);
      append(episodeId, T2);
      append(episodeId, T3);
      entityManager.clear();

      assertThat(
              guideRecentViewRepository.findAllByUserIdAndEpisodeIdIn(userId, List.of(episodeId)))
          .extracting(GuideRecentView::getCreatedAt)
          .containsExactlyInAnyOrder(T1, T2, T3);
    }

    @Test
    @DisplayName("앞 회차를 다시 봐도 앞선 행을 지우지 않는다")
    void keepsEarlierRowOnLowerEpisode() {
      append(episodeId(2, 5), T1);
      append(episodeId(1, 3), T2);
      entityManager.clear();

      assertThat(
              guideRecentViewRepository.findAllByUserIdAndEpisodeIdIn(
                  userId, List.of(episodeId(2, 5), episodeId(1, 3))))
          .extracting(GuideRecentView::getEpisodeId, GuideRecentView::getCreatedAt)
          .containsExactlyInAnyOrder(tuple(episodeId(2, 5), T1), tuple(episodeId(1, 3), T2));
    }
  }

  @Nested
  @DisplayName("동일 이벤트 중복 차단")
  class DuplicateEvent {

    @Test
    @DisplayName("같은 (사용자, 회차, 시각)으로 두 행을 넣으면 DB가 막는다")
    void uniqueConstraintRejectsSameEvent() {
      long episodeId = episodeId(2, 5);
      append(episodeId, T1);

      assertThatThrownBy(
              () ->
                  guideRecentViewRepository.saveAndFlush(
                      GuideRecentView.record(userId, episodeId, T1)))
          .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("시각이 다르면 같은 회차라도 막지 않는다")
    void allowsSameEpisodeAtDifferentTime() {
      long episodeId = episodeId(2, 5);
      append(episodeId, T1);
      append(episodeId, T2);
      entityManager.clear();

      assertThat(
              guideRecentViewRepository.findAllByUserIdAndEpisodeIdIn(userId, List.of(episodeId)))
          .hasSize(2);
    }
  }

  @Nested
  @DisplayName("작품별 최신 이벤트 파생")
  class LatestEventPerAnime {

    @Test
    @DisplayName("작품마다 최신 시각 행 하나씩만 준다")
    void returnsOneLatestPerAnime() {
      append(episodeId(1, 1), T1);
      append(episodeId(2, 5), T3);
      append(episodeId(otherAnimeId, 1, 2), T2);
      entityManager.clear();

      List<GuideRecentView> latest =
          guideRecentViewRepository.findAllById(
              guideRecentViewRepository.findLatestEventIdPerAnime(userId));

      // 이어보기 1그룹의 정렬 키가 이 파생값이다(§6 D-8).
      assertThat(latest)
          .extracting(GuideRecentView::getEpisodeId, GuideRecentView::getCreatedAt)
          .containsExactlyInAnyOrder(
              tuple(episodeId(2, 5), T3), tuple(episodeId(otherAnimeId, 1, 2), T2));
    }

    @Test
    @DisplayName("시각이 같으면 나중에 저장된 행을 준다")
    void breaksTieByLatestId() {
      GuideRecentView earlier = append(episodeId(1, 1), T1);
      GuideRecentView later = append(episodeId(1, 2), T1);
      entityManager.clear();

      assertThat(later.getId()).isGreaterThan(earlier.getId());
      assertThat(guideRecentViewRepository.findLatestEventIdPerAnime(userId))
          .containsExactly(later.getId());
    }

    @Test
    @DisplayName("다른 사용자의 이벤트는 섞이지 않는다")
    void isolatesByUser() {
      long otherUserId = fixtures.user();
      GuideRecentView mine = append(episodeId(1, 1), T1);
      guideRecentViewRepository.saveAndFlush(
          GuideRecentView.record(otherUserId, episodeId(1, 1), T3));
      entityManager.clear();

      assertThat(guideRecentViewRepository.findLatestEventIdPerAnime(userId))
          .containsExactly(mine.getId());
    }

    @Test
    @DisplayName("이벤트가 없으면 빈 목록이다")
    void returnsEmptyWithoutEvents() {
      assertThat(guideRecentViewRepository.findLatestEventIdPerAnime(userId)).isEmpty();
    }
  }

  private GuideRecentView append(long episodeId, Instant createdAt) {
    return guideRecentViewRepository.saveAndFlush(
        GuideRecentView.record(userId, episodeId, createdAt));
  }

  private long episodeId(int season, int episode) {
    return episodeId(animeId, season, episode);
  }

  private long episodeId(long anime, int season, int episode) {
    return fixtures.episodeId(anime, season, episode);
  }
}
