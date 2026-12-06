package com.yris.core.progress.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.yris.core.progress.ReadingHistoryFixtures;
import com.yris.core.progress.entity.GuideProgress;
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
 * 진행도 축의 누적 이벤트 저장과 파생 조회 (케이스 34 · §6 D-9 · ARCH §4).
 *
 * <p>검증 대상이 upsert에서 <b>append-only</b>로 바뀌었다: 쓰기는 표준 INSERT뿐이라 "덮어쓴다"가 아니라 "쌓인다"가 계약이고, 작품당 값 하나는
 * 저장이 아니라 {@code findLatestEventIdPerAnime} <b>파생</b>이 만든다.
 *
 * <p>같은 이벤트의 재삽입만 {@code UNIQUE (user_id, episode_id, created_at)}가 막는다 — 그 위반을 무시로 흡수하는 쪽은 서비스이고,
 * 여기서는 DB가 실제로 막는지만 본다.
 */
@PostgresDataJpaTest
class GuideProgressRepositoryTest {

  private static final Instant T1 = Instant.parse("2026-07-20T00:00:00Z");
  private static final Instant T2 = Instant.parse("2026-07-21T00:00:00Z");
  private static final Instant T3 = Instant.parse("2026-07-22T00:00:00Z");

  @Autowired private GuideProgressRepository guideProgressRepository;
  @Autowired private TestEntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  private ReadingHistoryFixtures fixtures;
  private long userId;
  private long animeId;
  private long otherAnimeId;

  @BeforeEach
  void setUp() {
    // 픽스처는 주입받은 JdbcTemplate으로 심는다 — 테스트 트랜잭션에 참여하므로 기본 롤백이 그대로 정리한다.
    fixtures = new ReadingHistoryFixtures(jdbcTemplate);
    userId = fixtures.user();
    animeId = fixtures.anime("프리렌", 2, 5);
    otherAnimeId = fixtures.anime("다른작품", 1, 3);
  }

  @Nested
  @DisplayName("이벤트 누적")
  class Accumulation {

    @Test
    @DisplayName("같은 회차를 세 번 선언하면 행이 세 개 쌓인다")
    void appendsRowPerDeclaration() {
      long episodeId = episodeId(2, 5);
      append(episodeId, T1);
      append(episodeId, T2);
      append(episodeId, T3);
      entityManager.clear();

      // upsert였다면 1행이었다 — 누적 이벤트 로그라 선언 횟수만큼 남는다(ARCH §4).
      assertThat(guideProgressRepository.findAllByUserIdAndEpisodeIdIn(userId, List.of(episodeId)))
          .extracting(GuideProgress::getCreatedAt)
          .containsExactlyInAnyOrder(T1, T2, T3);
    }

    @Test
    @DisplayName("낮은 회차 선언도 앞선 행을 지우지 않고 함께 남는다")
    void keepsEarlierRowOnLowerEpisode() {
      append(episodeId(2, 5), T1);
      append(episodeId(1, 3), T2);
      entityManager.clear();

      // 하향 선언은 거부도 갱신도 아니다 — 이벤트가 하나 더 생길 뿐이고 현재 값은 파생이 정한다(D-31).
      assertThat(
              guideProgressRepository.findAllByUserIdAndEpisodeIdIn(
                  userId, List.of(episodeId(2, 5), episodeId(1, 3))))
          .extracting(GuideProgress::getEpisodeId, GuideProgress::getCreatedAt)
          .containsExactlyInAnyOrder(tuple(episodeId(2, 5), T1), tuple(episodeId(1, 3), T2));
    }
  }

  @Nested
  @DisplayName("동일 이벤트 중복 차단")
  class DuplicateEvent {

    @Test
    @DisplayName("같은 (사용자, 회차, 시각)으로 두 행을 넣으면 DB가 막는다")
    void uniqueConstraintRejectsSameEvent() {
      // 멱등의 최종 방어는 제약이다 — 서비스의 무시 처리는 이 위반이 실제로 나야 성립한다(§6 D-9).
      long episodeId = episodeId(2, 5);
      append(episodeId, T1);

      assertThatThrownBy(
              () ->
                  guideProgressRepository.saveAndFlush(GuideProgress.record(userId, episodeId, T1)))
          .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    @DisplayName("시각이 다르면 같은 회차라도 막지 않는다")
    void allowsSameEpisodeAtDifferentTime() {
      long episodeId = episodeId(2, 5);
      append(episodeId, T1);
      append(episodeId, T2);
      entityManager.clear();

      assertThat(guideProgressRepository.findAllByUserIdAndEpisodeIdIn(userId, List.of(episodeId)))
          .hasSize(2);
    }

    @Test
    @DisplayName("회차가 다르면 같은 시각이라도 막지 않는다")
    void allowsDifferentEpisodeAtSameTime() {
      append(episodeId(1, 1), T1);
      append(episodeId(1, 2), T1);
      entityManager.clear();

      assertThat(
              guideProgressRepository.findAllByUserIdAndEpisodeIdIn(
                  userId, List.of(episodeId(1, 1), episodeId(1, 2))))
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

      List<GuideProgress> latest =
          guideProgressRepository.findAllById(
              guideProgressRepository.findLatestEventIdPerAnime(userId));

      // 작품 그룹핑은 episode→season 조인으로 파생한다 — 두 축 테이블에 anime_id 컬럼이 없다.
      assertThat(latest)
          .extracting(GuideProgress::getEpisodeId, GuideProgress::getCreatedAt)
          .containsExactlyInAnyOrder(
              tuple(episodeId(2, 5), T3), tuple(episodeId(otherAnimeId, 1, 2), T2));
    }

    @Test
    @DisplayName("시각이 같으면 나중에 저장된 행을 준다")
    void breaksTieByLatestId() {
      GuideProgress earlier = append(episodeId(1, 1), T1);
      GuideProgress later = append(episodeId(1, 2), T1);
      entityManager.clear();

      // 2차 키가 없으면 "작품별 1건"이 동률에서 깨진다 — 정렬이 결정적이어야 응답도 재현된다.
      assertThat(later.getId()).isGreaterThan(earlier.getId());
      assertThat(guideProgressRepository.findLatestEventIdPerAnime(userId))
          .containsExactly(later.getId());
    }

    @Test
    @DisplayName("다른 사용자의 이벤트는 섞이지 않는다")
    void isolatesByUser() {
      long otherUserId = fixtures.user();
      GuideProgress mine = append(episodeId(1, 1), T1);
      guideProgressRepository.saveAndFlush(GuideProgress.record(otherUserId, episodeId(1, 1), T3));
      entityManager.clear();

      assertThat(guideProgressRepository.findLatestEventIdPerAnime(userId))
          .containsExactly(mine.getId());
    }

    @Test
    @DisplayName("이벤트가 없으면 빈 목록이다")
    void returnsEmptyWithoutEvents() {
      assertThat(guideProgressRepository.findLatestEventIdPerAnime(userId)).isEmpty();
    }
  }

  private GuideProgress append(long episodeId, Instant createdAt) {
    return guideProgressRepository.saveAndFlush(GuideProgress.record(userId, episodeId, createdAt));
  }

  private long episodeId(int season, int episode) {
    return episodeId(animeId, season, episode);
  }

  private long episodeId(long anime, int season, int episode) {
    return fixtures.episodeId(anime, season, episode);
  }
}
