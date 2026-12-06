package com.yris.core.guide.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;

import com.yris.core.guide.repository.GuideViewRepository;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException;

/**
 * 가이드 게시본 저장소 연결 예열 — 켜졌을 때만 없는 키를 몇 번 읽고, 실패하거나 늦어도 기동을 막지 않는다.
 *
 * <p>예열이 준비 상태보다 먼저 끝나는지는 실행 순서의 문제라 여기서 보지 않는다(로컬 기동으로 확인).
 */
@ExtendWith(MockitoExtension.class)
class GuideStoreWarmupTest {

  private static final Duration LIMIT = Duration.ofSeconds(10);

  @Mock private GuideViewRepository viewRepository;

  @Test
  @DisplayName("꺼져 있으면 저장소를 부르지 않는다")
  void disabledDoesNothing() {
    new GuideStoreWarmup(viewRepository, false, LIMIT).run(new DefaultApplicationArguments());

    then(viewRepository).shouldHaveNoInteractions();
  }

  @Test
  @DisplayName("켜져 있으면 게시 이력이 있을 수 없는 작품 번호를 정해진 횟수만큼 읽는다")
  void enabledReadsProbeKey() {
    given(viewRepository.findPublishedCeilings(anyList()))
        .willReturn(CompletableFuture.completedFuture(Map.of()));

    new GuideStoreWarmup(viewRepository, true, LIMIT).run(new DefaultApplicationArguments());

    then(viewRepository)
        .should(times(GuideStoreWarmup.ATTEMPTS))
        .findPublishedCeilings(List.of(GuideStoreWarmup.PROBE_ANIME_ID));
  }

  @Test
  @DisplayName("저장소가 실패하면 남은 호출을 멈추고 예외 없이 끝난다")
  void failureDoesNotBlockStartup() {
    given(viewRepository.findPublishedCeilings(anyList()))
        .willReturn(
            CompletableFuture.failedFuture(DynamoDbException.builder().message("down").build()));

    GuideStoreWarmup warmup = new GuideStoreWarmup(viewRepository, true, LIMIT);

    assertThatCode(() -> warmup.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
    then(viewRepository).should(times(1)).findPublishedCeilings(anyList());
  }

  @Test
  @DisplayName("저장소가 상한 안에 답하지 않으면 기다리지 않고 예외 없이 끝난다")
  void slowStoreIsAbandoned() {
    given(viewRepository.findPublishedCeilings(anyList())).willReturn(new CompletableFuture<>());

    GuideStoreWarmup warmup = new GuideStoreWarmup(viewRepository, true, Duration.ofMillis(50));

    assertThatCode(() -> warmup.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
    then(viewRepository).should(times(1)).findPublishedCeilings(anyList());
  }

  @Test
  @DisplayName("저장소 요청 조립 단계에서 바로 던져도 기동을 막지 않는다")
  void synchronousThrowIsSwallowed() {
    given(viewRepository.findPublishedCeilings(anyList()))
        .willThrow(DynamoDbException.builder().message("bad request").build());

    GuideStoreWarmup warmup = new GuideStoreWarmup(viewRepository, true, LIMIT);

    assertThatCode(() -> warmup.run(new DefaultApplicationArguments())).doesNotThrowAnyException();
    then(viewRepository).should(times(1)).findPublishedCeilings(anyList());
  }
}
