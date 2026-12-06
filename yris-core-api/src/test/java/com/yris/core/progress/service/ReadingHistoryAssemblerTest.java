package com.yris.core.progress.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult.AxisPoint;
import com.yris.core.progress.dto.interdomain.result.ReadingHistoryResult.Item;
import com.yris.core.progress.entity.GuideProgress;
import com.yris.core.progress.entity.GuideRecentView;
import com.yris.core.progress.repository.AnimeCatalogRepository;
import com.yris.core.progress.repository.AnimeCatalogRepository.AnimeTitle;
import com.yris.core.progress.repository.AnimeCatalogRepository.EpisodeKey;
import com.yris.core.progress.repository.GuideProgressRepository;
import com.yris.core.progress.repository.GuideRecentViewRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 이어보기 조립·2그룹 정렬 — 작품별 축 값 두 벌을 조합표로 고정한다(케이스 33 · §6 D-8 · D-40).
 *
 * <p>입력이 엔티티 목록이 아니라 <b>작품별 {@code AxisPoint} 맵</b>이다(2026-07-25 개정): 현재 값이 저장이 아니라 파생이 되면서, 조립은
 * "최신 이벤트에서 이미 뽑힌 값"만 받는다. 덕분에 정렬·폴백 규칙이 DB 없이 표 하나로 검증된다.
 */
@ExtendWith(MockitoExtension.class)
class ReadingHistoryAssemblerTest {

  private static final Long USER_ID = 7L;

  private static final Instant T1 = Instant.parse("2026-07-20T00:00:00Z");
  private static final Instant T2 = Instant.parse("2026-07-21T00:00:00Z");
  private static final Instant T3 = Instant.parse("2026-07-22T00:00:00Z");

  private static final Map<Long, AnimeTitle> TITLES =
      Map.of(
          1L, new AnimeTitle("작품1", "Anime1"),
          2L, new AnimeTitle("작품2", "Anime2"),
          3L, new AnimeTitle("작품3", "Anime3"),
          4L, new AnimeTitle("작품4", "Anime4"));

  @Mock private GuideProgressRepository guideProgressRepository;
  @Mock private GuideRecentViewRepository guideRecentViewRepository;
  @Mock private AnimeCatalogRepository animeCatalogRepository;

  @Nested
  @DisplayName("두 축 조합표")
  class AxisCombinations {

    @Test
    @DisplayName("네 조합이 한 번에 섞여도 순서와 항목 값이 결정적이다")
    void ordersAllCombinations() {
      // ① 두 축 다 있음(1) ② 최근 조회만(2) ③ 진행도만(3) ④ 진행도만·③과 시각 동률(4)
      ReadingHistoryResult result =
          ReadingHistoryAssembler.assemble(
              Map.of(1L, point(1, 3, T1), 3L, point(1, 2, T2), 4L, point(1, 1, T2)),
              Map.of(1L, point(2, 5, T3), 2L, point(1, 1, T2)),
              TITLES);

      assertThat(result.items())
          .extracting(
              Item::animeId,
              item -> item.landing().season(),
              item -> item.landing().episode(),
              Item::progress,
              Item::recentView)
          .containsExactly(
              tuple(1L, 2, 5, point(1, 3, T1), point(2, 5, T3)),
              tuple(2L, 1, 1, null, point(1, 1, T2)),
              tuple(3L, 1, 2, point(1, 2, T2), null),
              tuple(4L, 1, 1, point(1, 1, T2), null));
    }
  }

  @Nested
  @DisplayName("2그룹 정렬")
  class TwoGroupOrder {

    @Test
    @DisplayName("최근 조회가 있는 작품이 앞, 선언만 한 작품이 뒤로 간다")
    void recentViewedComeFirst() {
      // 선언 시각이 가장 최신인 작품(3)이라도 최근 조회 그룹을 앞지르지 못한다 —
      // 단일 COALESCE 정렬이었다면 3이 맨 앞이 됐을 배치다(§6 D-8 기각 대안).
      ReadingHistoryResult result =
          ReadingHistoryAssembler.assemble(
              Map.of(1L, at(T1), 3L, at(T3), 4L, at(T2)), Map.of(1L, at(T1), 2L, at(T2)), TITLES);

      assertThat(result.items()).extracting(Item::animeId).containsExactly(2L, 1L, 3L, 4L);
    }

    @Test
    @DisplayName("그룹 안에서는 각 그룹의 기준 시각 내림차순이다")
    void newestFirstWithinGroup() {
      ReadingHistoryResult result =
          ReadingHistoryAssembler.assemble(
              Map.of(3L, at(T1), 4L, at(T3)), Map.of(1L, at(T1), 2L, at(T3)), TITLES);

      // 1그룹은 최근 조회 시각(2 > 1), 2그룹은 선언 시각(4 > 3) 기준이다.
      assertThat(result.items()).extracting(Item::animeId).containsExactly(2L, 1L, 4L, 3L);
    }

    @Test
    @DisplayName("1그룹에서 시각이 같으면 작품 id 오름차순으로 고정된다")
    void tieBreaksByAnimeIdInFirstGroup() {
      ReadingHistoryResult result =
          ReadingHistoryAssembler.assemble(
              Map.of(), Map.of(3L, at(T1), 1L, at(T1), 2L, at(T1)), TITLES);

      assertThat(result.items()).extracting(Item::animeId).containsExactly(1L, 2L, 3L);
    }

    @Test
    @DisplayName("2그룹에서 시각이 같아도 작품 id 오름차순으로 고정된다")
    void tieBreaksByAnimeIdInSecondGroup() {
      // 3차 키가 없으면 같은 시각의 순서가 맵 순회에 따라 흔들려 화면·테스트가 재현되지 않는다.
      ReadingHistoryResult result =
          ReadingHistoryAssembler.assemble(
              Map.of(3L, at(T1), 1L, at(T1), 2L, at(T1)), Map.of(), TITLES);

      assertThat(result.items()).extracting(Item::animeId).containsExactly(1L, 2L, 3L);
    }
  }

  @Nested
  @DisplayName("항목 조립")
  class ItemAssembly {

    @Test
    @DisplayName("착지는 최근 조회, 없으면 진행도로 폴백한다")
    void landingFallsBackToProgress() {
      ReadingHistoryResult result =
          ReadingHistoryAssembler.assemble(
              Map.of(1L, point(1, 3, T1), 2L, point(1, 2, T1)),
              Map.of(1L, point(2, 5, T2)),
              TITLES);

      Item viewed = result.items().getFirst();
      Item declaredOnly = result.items().get(1);
      assertThat(viewed.landing().season()).isEqualTo(2);
      assertThat(viewed.landing().episode()).isEqualTo(5);
      // 최근 조회가 없는 작품만 진행도로 착지한다(D-40) — 목록에서 빠지지도 않는다.
      assertThat(declaredOnly.landing().season()).isEqualTo(1);
      assertThat(declaredOnly.landing().episode()).isEqualTo(2);
      assertThat(declaredOnly.recentView()).isNull();
    }

    @Test
    @DisplayName("제목 2언어를 그대로 실어 준다")
    void carriesBothTitles() {
      ReadingHistoryResult result =
          ReadingHistoryAssembler.assemble(Map.of(1L, at(T1)), Map.of(), TITLES);

      assertThat(result.items())
          .singleElement()
          .extracting(Item::titleKo, Item::titleEn)
          .containsExactly("작품1", "Anime1");
    }

    @Test
    @DisplayName("두 축이 모두 비면 빈 목록이다")
    void emptyWhenNoAxis() {
      assertThat(ReadingHistoryAssembler.assemble(Map.of(), Map.of(), Map.of()).items()).isEmpty();
    }

    @Test
    @DisplayName("제목 없는 작품이 섞이면 조용히 넘기지 않고 드러낸다")
    void failsWhenTitleIsMissing() {
      // 두 축 모두 episode에 물리 FK를 걸므로(V4) 이 상태는 스키마 불변식이 깨진 것이다.
      assertThatThrownBy(
              () -> ReadingHistoryAssembler.assemble(Map.of(9L, at(T1)), Map.of(), TITLES))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("9");
    }
  }

  @Nested
  @DisplayName("파생 현재 값 적재")
  class Load {

    @Test
    @DisplayName("축별 최신 이벤트를 회차 좌표·제목과 합쳐 항목을 만든다")
    void joinsLatestEventsWithPositions() {
      given(guideProgressRepository.findLatestEventIdPerAnime(USER_ID)).willReturn(List.of(11L));
      given(guideProgressRepository.findAllById(List.of(11L)))
          .willReturn(List.of(GuideProgress.record(USER_ID, 101L, T1)));
      given(guideRecentViewRepository.findLatestEventIdPerAnime(USER_ID)).willReturn(List.of(21L));
      given(guideRecentViewRepository.findAllById(List.of(21L)))
          .willReturn(List.of(GuideRecentView.record(USER_ID, 102L, T3)));
      given(animeCatalogRepository.findEpisodePositions(any()))
          .willReturn(Map.of(101L, new EpisodeKey(1L, 1, 3), 102L, new EpisodeKey(1L, 2, 5)));
      given(animeCatalogRepository.findTitles(any())).willReturn(TITLES);

      ReadingHistoryResult result = load();

      // 저장은 회차 id 단일이라 (시즌, 회차)는 이 역변환에서만 나온다(§4).
      assertThat(result.items())
          .singleElement()
          .extracting(Item::animeId, Item::progress, Item::recentView)
          .containsExactly(1L, point(1, 3, T1), point(2, 5, T3));
    }

    @Test
    @DisplayName("작품 축에 없는 회차가 섞이면 조용히 넘기지 않고 드러낸다")
    void failsWhenEpisodePositionIsMissing() {
      given(guideProgressRepository.findLatestEventIdPerAnime(USER_ID)).willReturn(List.of(11L));
      given(guideProgressRepository.findAllById(List.of(11L)))
          .willReturn(List.of(GuideProgress.record(USER_ID, 101L, T1)));
      given(guideRecentViewRepository.findLatestEventIdPerAnime(USER_ID)).willReturn(List.of());
      given(guideRecentViewRepository.findAllById(List.of())).willReturn(List.of());
      given(animeCatalogRepository.findEpisodePositions(any())).willReturn(Map.of());

      assertThatThrownBy(() -> load())
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("101");
    }
  }

  private ReadingHistoryResult load() {
    return ReadingHistoryAssembler.load(
        USER_ID, guideProgressRepository, guideRecentViewRepository, animeCatalogRepository);
  }

  private static AxisPoint point(int season, int episode, Instant updatedAt) {
    return new AxisPoint(season, episode, updatedAt);
  }

  /** 정렬만 보는 테스트의 축 값 — 회차 좌표는 순서에 관여하지 않는다. */
  private static AxisPoint at(Instant updatedAt) {
    return new AxisPoint(1, 1, updatedAt);
  }
}
