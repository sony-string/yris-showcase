package com.yris.core.guide.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import com.yris.core.guide.dto.interdomain.query.GuideViewabilityQuery;
import com.yris.core.guide.dto.interdomain.result.GuideViewabilityResult;
import com.yris.core.guide.repository.GuideCatalogRepository;
import com.yris.core.guide.repository.GuideViewRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/**
 * 작품별 가이드 열람 가능 여부의 판정과 3값 계약 (SPEC-FDH-27-entry §4 B7~B16 · ARCH-FDH-27 LD-12).
 *
 * <p>요점은 둘이다 — «게시 상한 이내에 공개된 회차가 있는가»로 가르는 것, 그리고 판정하지 못한 작품이 「없음」으로 새지 않고 결과에서 빠지는 것.
 *
 * <p>지연·미처리 키·101건은 통합 환경에서 만들기 어려워 저장소를 대역으로 둔다. 실제 저장소와 회차 축에서 값이 갈리는지는 통합 테스트(B7~B12)가 본다.
 */
@ExtendWith(MockitoExtension.class)
class GuideViewabilityServiceTest {

  private static final long FRIEREN = 6L;
  private static final long KONOSUBA = 7L;

  @Mock private GuideViewRepository viewRepository;
  @Mock private GuideCatalogRepository catalogRepository;
  @Mock private GuideViewabilitySnapshot snapshot;

  private final MeterRegistry meterRegistry = new SimpleMeterRegistry();

  private GuideViewabilityService service;

  @BeforeEach
  void setUp() {
    service =
        new GuideViewabilityService(
            viewRepository, new GuideViewabilityJudge(catalogRepository), snapshot, meterRegistry);
  }

  @Nested
  @DisplayName("게시 상한 이내에 공개된 회차가 있어야 볼 수 있는 가이드가 있다")
  class Judgment {

    @Test
    @DisplayName("B7 — 가장 앞 공개 회차가 게시 상한 이내면 있음이고, 작품 메타 아이템이 없으면 없음이다")
    void publishedAndOpened() {
      givenCeilings(Map.of(FRIEREN, Optional.of(14), KONOSUBA, Optional.empty()));
      given(catalogRepository.findFirstOpenedAbsoluteNumbers(List.of(FRIEREN)))
          .willReturn(Map.of(FRIEREN, 1));

      GuideViewabilityResult result = find(FRIEREN, KONOSUBA);

      assertThat(result.viewableByAnimeId())
          .containsOnly(entry(FRIEREN, true), entry(KONOSUBA, false));
    }

    @Test
    @DisplayName("B8 — 게시본이 있어도 공개된 회차가 하나도 없으면 없음이다")
    void everyEpisodeClosed() {
      givenCeilings(Map.of(FRIEREN, Optional.of(14)));
      given(catalogRepository.findFirstOpenedAbsoluteNumbers(List.of(FRIEREN)))
          .willReturn(Map.of());

      assertThat(find(FRIEREN).viewableByAnimeId()).containsOnly(entry(FRIEREN, false));
    }

    @Test
    @DisplayName("B9 — 공개된 회차가 게시 상한 밖에만 있으면 없음이다")
    void openedOnlyBeyondTheCeiling() {
      givenCeilings(Map.of(FRIEREN, Optional.of(3)));
      given(catalogRepository.findFirstOpenedAbsoluteNumbers(List.of(FRIEREN)))
          .willReturn(Map.of(FRIEREN, 4));

      assertThat(find(FRIEREN).viewableByAnimeId()).containsOnly(entry(FRIEREN, false));
    }

    @Test
    @DisplayName("B10 — 게시 상한 회차 하나만 공개돼 있어도 있음이다")
    void openedExactlyAtTheCeiling() {
      givenCeilings(Map.of(FRIEREN, Optional.of(14)));
      given(catalogRepository.findFirstOpenedAbsoluteNumbers(List.of(FRIEREN)))
          .willReturn(Map.of(FRIEREN, 14));

      assertThat(find(FRIEREN).viewableByAnimeId()).containsOnly(entry(FRIEREN, true));
    }

    @Test
    @DisplayName("작품 메타 아이템이 있는 작품이 없으면 회차 축을 읽지 않는다")
    void skipsTheEpisodeAxisWhenNothingIsPublished() {
      givenCeilings(Map.of(FRIEREN, Optional.empty(), KONOSUBA, Optional.empty()));

      GuideViewabilityResult result = find(FRIEREN, KONOSUBA);

      assertThat(result.viewableByAnimeId())
          .containsOnly(entry(FRIEREN, false), entry(KONOSUBA, false));
      then(catalogRepository).shouldHaveNoInteractions();
    }
  }

  @Test
  @DisplayName("B16 — 작품이 0건이면 저장소를 부르지 않는다")
  void skipsTheStoreForNoAnime() {
    find();

    then(viewRepository).shouldHaveNoInteractions();
    then(catalogRepository).shouldHaveNoInteractions();
  }

  @Nested
  @DisplayName("판정하지 못하면 없음이 아니라 모름(null)이다")
  class Unknown {

    @Test
    @DisplayName("B12 — 조회가 예외로 끝나면 전부 모름이고 지표 reason:dynamodb가 오른다")
    void failedLookup() {
      given(viewRepository.findPublishedCeilings(anyList()))
          .willReturn(
              CompletableFuture.failedFuture(
                  DynamoDbException.builder().message("throttled").build()));

      GuideViewabilityResult result = find(FRIEREN, KONOSUBA);

      assertThat(result.viewableByAnimeId()).isEmpty();
      assertThat(unavailableCount("dynamodb")).isEqualTo(1);
    }

    @Test
    @DisplayName("B12 — 요청 조립 단계에서 동기로 던져도 같은 결과다")
    void synchronousThrow() {
      willThrow(DynamoDbException.builder().message("bad request").build())
          .given(viewRepository)
          .findPublishedCeilings(anyList());

      assertThat(find(FRIEREN).viewableByAnimeId()).isEmpty();
      assertThat(unavailableCount("dynamodb")).isEqualTo(1);
    }

    @Test
    @DisplayName("B13 — 대기 상한 안에 끝나지 않으면 전부 모름이고 지표 reason:timeout이 오른다")
    void slowerThanTheWaitLimit() {
      given(viewRepository.findPublishedCeilings(anyList())).willReturn(new CompletableFuture<>());

      assertThat(find(FRIEREN).viewableByAnimeId()).isEmpty();
      assertThat(unavailableCount("timeout")).isEqualTo(1);
    }

    @Test
    @DisplayName("B14 — 저장소가 처리하지 못한 작품만 모름이고 지표 reason:unprocessed가 오른다")
    void unprocessedKey() {
      givenCeilings(Map.of(FRIEREN, Optional.of(14)));
      given(catalogRepository.findFirstOpenedAbsoluteNumbers(List.of(FRIEREN)))
          .willReturn(Map.of(FRIEREN, 1));

      GuideViewabilityResult result = find(FRIEREN, KONOSUBA);

      assertThat(result.viewableByAnimeId()).containsOnly(entry(FRIEREN, true));
      assertThat(unavailableCount("unprocessed")).isEqualTo(1);
    }

    @Test
    @DisplayName("B15 — 작품이 100건을 넘으면 저장소를 부르지 않고 전부 모름이며 지표 reason:over-limit이 오른다")
    void moreThanOneBatch() {
      List<Long> animeIds = LongStream.rangeClosed(1, 101).boxed().toList();

      GuideViewabilityResult result = service.find(new GuideViewabilityQuery(animeIds));

      assertThat(result.viewableByAnimeId()).isEmpty();
      then(viewRepository).shouldHaveNoInteractions();
      assertThat(unavailableCount("over-limit")).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("판정 사본이 켜져 있으면 요청은 저장소를 부르지 않고 사본만 읽는다")
  class FromSnapshot {

    @Test
    @DisplayName("사본이 아는 작품은 사본 값으로, 모르는 작품은 결과에서 빠진다")
    void readsOnlyTheSnapshot() {
      given(snapshot.isEnabled()).willReturn(true);
      given(snapshot.isFilled()).willReturn(true);
      given(snapshot.find(List.of(FRIEREN, KONOSUBA))).willReturn(Map.of(FRIEREN, true));

      GuideViewabilityResult result = find(FRIEREN, KONOSUBA);

      assertThat(result.viewableByAnimeId()).containsOnly(entry(FRIEREN, true));
      then(viewRepository).shouldHaveNoInteractions();
      then(catalogRepository).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("사본이 아직 한 번도 채워지지 않았으면 요청마다 저장소에 묻는 길로 판정한다")
    void unfilledSnapshotFallsBackToTheStore() {
      given(snapshot.isEnabled()).willReturn(true);
      given(snapshot.isFilled()).willReturn(false);
      givenCeilings(Map.of(FRIEREN, Optional.of(14)));
      given(catalogRepository.findFirstOpenedAbsoluteNumbers(List.of(FRIEREN)))
          .willReturn(Map.of(FRIEREN, 1));

      assertThat(find(FRIEREN).viewableByAnimeId()).containsOnly(entry(FRIEREN, true));
      then(snapshot).should(never()).find(anyList());
    }

    @Test
    @DisplayName("한 번에 묻는 작품이 100건을 넘어도 사본은 답한다 — 판정 실패 지표는 오르지 않는다")
    void moreThanOneBatchFromSnapshot() {
      List<Long> animeIds = LongStream.rangeClosed(1, 101).boxed().toList();
      given(snapshot.isEnabled()).willReturn(true);
      given(snapshot.isFilled()).willReturn(true);
      given(snapshot.find(animeIds)).willReturn(Map.of(1L, true));

      GuideViewabilityResult result = service.find(new GuideViewabilityQuery(animeIds));

      assertThat(result.viewableByAnimeId()).containsOnly(entry(1L, true));
      assertThat(unavailableCount("over-limit")).isZero();
    }
  }

  private void givenCeilings(Map<Long, Optional<Integer>> ceilings) {
    given(viewRepository.findPublishedCeilings(anyList()))
        .willReturn(CompletableFuture.completedFuture(ceilings));
  }

  private GuideViewabilityResult find(Long... animeIds) {
    return service.find(new GuideViewabilityQuery(List.of(animeIds)));
  }

  private double unavailableCount(String reason) {
    var counter =
        meterRegistry.find("yris.guide.viewability.unavailable").tag("reason", reason).counter();
    return counter == null ? 0 : counter.count();
  }
}
