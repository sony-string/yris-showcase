package com.yris.core.guide.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;

import com.yris.core.guide.repository.GuideCatalogRepository;
import com.yris.core.guide.repository.GuideViewRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.dao.DataAccessResourceFailureException;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/**
 * 가이드 열람 가능 여부 판정 사본 — 기동 때와 주기마다 공개 작품 전부를 판정해 메모리에 두고, 갱신이 실패하거나 일부만 답하면 직전 값을 쓴다.
 *
 * <p>판정 규칙 자체(게시 상한과 첫 공개 회차의 비교)는 {@link GuideViewabilityServiceTest}가 본다. 여기서는 사본의 채움·교체·보존만 본다.
 */
@ExtendWith(MockitoExtension.class)
class GuideViewabilitySnapshotTest {

  private static final long FRIEREN = 6L;
  private static final long KONOSUBA = 7L;
  private static final Duration WAIT_LIMIT = Duration.ofSeconds(5);

  /** 주기 갱신 간격 — 테스트 중에는 돌지 않을 만큼 길게 둔다. */
  private static final Duration INTERVAL = Duration.ofMinutes(10);

  @Mock private GuideViewRepository viewRepository;
  @Mock private GuideCatalogRepository catalogRepository;

  private final MeterRegistry meterRegistry = new SimpleMeterRegistry();
  private final MovableClock clock = new MovableClock(Instant.parse("2026-11-18T00:00:00Z"));

  private GuideViewabilitySnapshot snapshot;

  @BeforeEach
  void setUp() {
    snapshot = snapshot(true, WAIT_LIMIT);
  }

  @AfterEach
  void tearDown() {
    snapshot.stop();
  }

  @Test
  @DisplayName("꺼져 있으면 기동 때 아무것도 읽지 않고 지표도 만들지 않는다")
  void disabledDoesNothing() {
    MeterRegistry ownRegistry = new SimpleMeterRegistry();
    GuideViewabilitySnapshot disabled =
        new GuideViewabilitySnapshot(
            viewRepository,
            catalogRepository,
            new GuideViewabilityJudge(catalogRepository),
            ownRegistry,
            clock,
            false,
            WAIT_LIMIT,
            WAIT_LIMIT,
            INTERVAL);

    disabled.run(new DefaultApplicationArguments());

    then(viewRepository).shouldHaveNoInteractions();
    then(catalogRepository).shouldHaveNoInteractions();
    assertThat(ownRegistry.find(GuideViewabilitySnapshot.AGE_GAUGE).gauge()).isNull();
    assertThat(disabled.find(List.of(FRIEREN))).isEmpty();
  }

  @Test
  @DisplayName("기동 때 공개 작품 전부를 판정해 채우고, 사본에 없는 작품은 답하지 않는다")
  void startupFillsTheSnapshot() {
    givenOpened(FRIEREN, KONOSUBA);
    givenCeilings(Map.of(FRIEREN, Optional.of(14), KONOSUBA, Optional.empty()));
    given(catalogRepository.findFirstOpenedAbsoluteNumbers(List.of(FRIEREN)))
        .willReturn(Map.of(FRIEREN, 1));

    snapshot.run(new DefaultApplicationArguments());

    assertThat(snapshot.isFilled()).isTrue();
    assertThat(snapshot.find(List.of(FRIEREN, KONOSUBA, 99L)))
        .containsOnly(entry(FRIEREN, true), entry(KONOSUBA, false));
  }

  @Test
  @DisplayName("기동 때 채우기가 실패하면 정해진 횟수까지 다시 시도한다")
  void startupRetries() {
    given(catalogRepository.findOpenedAnimeIds())
        .willThrow(new DataAccessResourceFailureException("pg starting"))
        .willReturn(List.of(FRIEREN));
    givenCeilings(Map.of(FRIEREN, Optional.empty()));

    snapshot.run(new DefaultApplicationArguments());

    assertThat(snapshot.isFilled()).isTrue();
    then(catalogRepository).should(times(2)).findOpenedAnimeIds();
  }

  @Test
  @DisplayName("기동 때 끝내 채우지 못해도 기동을 막지 않고 채워지지 않은 상태로 남는다")
  void startupGivesUpWithoutBlocking() {
    willThrow(new DataAccessResourceFailureException("pg down"))
        .given(catalogRepository)
        .findOpenedAnimeIds();

    snapshot.run(new DefaultApplicationArguments());

    assertThat(snapshot.isFilled()).isFalse();
    assertThat(failedCount("database")).isEqualTo(GuideViewabilitySnapshot.STARTUP_ATTEMPTS);
  }

  @Test
  @DisplayName("공개 작품이 100건을 넘으면 저장소를 100건씩 나눠 부른다")
  void splitsIntoBatches() {
    List<Long> opened = LongStream.rangeClosed(1, 150).boxed().toList();
    given(catalogRepository.findOpenedAnimeIds()).willReturn(opened);
    given(viewRepository.findPublishedCeilings(anyList()))
        .willAnswer(
            invocation -> {
              List<Long> batch = invocation.getArgument(0);
              Map<Long, Optional<Integer>> none =
                  batch.stream().collect(Collectors.toMap(id -> id, id -> Optional.empty()));
              return CompletableFuture.completedFuture(none);
            });

    snapshot.refresh();

    then(viewRepository).should().findPublishedCeilings(opened.subList(0, 100));
    then(viewRepository).should().findPublishedCeilings(opened.subList(100, 150));
    assertThat(snapshot.find(opened)).hasSize(150).doesNotContainValue(true);
  }

  @Test
  @DisplayName("저장소가 실패하면 직전 사본을 계속 쓰고 실패를 reason:dynamodb로 센다")
  void storeFailureKeepsThePreviousSnapshot() {
    fillWithFrierenViewable();
    given(viewRepository.findPublishedCeilings(anyList()))
        .willReturn(
            CompletableFuture.failedFuture(
                DynamoDbException.builder().message("throttled").build()));

    snapshot.refresh();

    assertThat(snapshot.find(List.of(FRIEREN))).containsOnly(entry(FRIEREN, true));
    assertThat(failedCount("dynamodb")).isEqualTo(1);
  }

  @Test
  @DisplayName("저장소가 상한 안에 답하지 않으면 갱신을 포기하고 실패를 reason:timeout으로 센다")
  void slowStoreKeepsThePreviousSnapshot() {
    fillWithFrierenViewable();
    GuideViewabilitySnapshot impatient = snapshot(true, Duration.ofMillis(50));
    given(viewRepository.findPublishedCeilings(anyList())).willReturn(new CompletableFuture<>());

    impatient.refresh();

    assertThat(failedCount("timeout")).isEqualTo(1);
  }

  @Test
  @DisplayName("공개 작품 목록을 읽지 못하면 직전 사본을 계속 쓰고 실패를 reason:database로 센다")
  void databaseFailureKeepsThePreviousSnapshot() {
    fillWithFrierenViewable();
    willThrow(new DataAccessResourceFailureException("pg down"))
        .given(catalogRepository)
        .findOpenedAnimeIds();

    snapshot.refresh();

    assertThat(snapshot.find(List.of(FRIEREN))).containsOnly(entry(FRIEREN, true));
    assertThat(failedCount("database")).isEqualTo(1);
  }

  @Test
  @DisplayName("저장소가 일부 작품을 답하지 못하면 그 작품만 직전 값을 쓰고 부분 갱신을 센다")
  void unansweredKeepsOnlyThoseValues() {
    fillWithFrierenViewable();
    givenOpened(FRIEREN, KONOSUBA);
    givenCeilings(Map.of(KONOSUBA, Optional.empty()));

    snapshot.refresh();

    assertThat(snapshot.find(List.of(FRIEREN, KONOSUBA)))
        .containsOnly(entry(FRIEREN, true), entry(KONOSUBA, false));
    assertThat(meterRegistry.counter(GuideViewabilitySnapshot.REFRESH_PARTIAL).count())
        .isEqualTo(1);
  }

  @Test
  @DisplayName("공개가 풀린 작품은 다음 갱신에서 사본에서 빠진다 — 사본은 통째로 바뀐다")
  void replacesTheWholeSnapshot() {
    fillWithFrierenViewable();
    givenOpened(KONOSUBA);
    givenCeilings(Map.of(KONOSUBA, Optional.empty()));

    snapshot.refresh();

    assertThat(snapshot.find(List.of(FRIEREN, KONOSUBA))).containsOnly(entry(KONOSUBA, false));
  }

  @Test
  @DisplayName("사본 나이 지표는 마지막 성공 갱신부터 흐른 초다 — 실패한 갱신은 나이를 되돌리지 않는다")
  void ageGaugeTracksTheLastSuccess() {
    fillWithFrierenViewable();
    clock.advance(Duration.ofSeconds(90));
    willThrow(new DataAccessResourceFailureException("pg down"))
        .given(catalogRepository)
        .findOpenedAnimeIds();

    snapshot.refresh();

    assertThat(meterRegistry.get(GuideViewabilitySnapshot.AGE_GAUGE).gauge().value())
        .isEqualTo(90.0);
  }

  private void fillWithFrierenViewable() {
    givenOpened(FRIEREN);
    givenCeilings(Map.of(FRIEREN, Optional.of(14)));
    given(catalogRepository.findFirstOpenedAbsoluteNumbers(List.of(FRIEREN)))
        .willReturn(Map.of(FRIEREN, 1));
    snapshot.refresh();
  }

  private void givenOpened(Long... animeIds) {
    given(catalogRepository.findOpenedAnimeIds()).willReturn(List.of(animeIds));
  }

  private void givenCeilings(Map<Long, Optional<Integer>> ceilings) {
    given(viewRepository.findPublishedCeilings(anyList()))
        .willReturn(CompletableFuture.completedFuture(ceilings));
  }

  private GuideViewabilitySnapshot snapshot(boolean enabled, Duration waitLimit) {
    return new GuideViewabilitySnapshot(
        viewRepository,
        catalogRepository,
        new GuideViewabilityJudge(catalogRepository),
        meterRegistry,
        clock,
        enabled,
        waitLimit,
        waitLimit,
        INTERVAL);
  }

  private double failedCount(String reason) {
    var counter =
        meterRegistry.find(GuideViewabilitySnapshot.REFRESH_FAILED).tag("reason", reason).counter();
    return counter == null ? 0 : counter.count();
  }

  /** 테스트가 시간을 앞으로 돌리는 시계. */
  private static final class MovableClock extends Clock {

    private Instant now;

    MovableClock(Instant now) {
      this.now = now;
    }

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
