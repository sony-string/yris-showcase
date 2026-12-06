package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RetryPairsTest {

  private static final IntConsumer IGNORED = pending -> {};

  private static RetryPairs.Pair pair(int i) {
    return new RetryPairs.Pair("r", "c" + i);
  }

  @Test
  @DisplayName("상한까지는 담고, 상한을 넘기는 쌍이 오면 목록을 비우고 넘침을 알린다")
  void overflowsBeyondCap() {
    RetryPairs pairs = new RetryPairs(3);

    assertThat(pairs.addAll(List.of(pair(1), pair(2), pair(3)), IGNORED)).isFalse();
    assertThat(pairs.size()).isEqualTo(3);
    assertThat(pairs.addAll(List.of(pair(4)), IGNORED)).isTrue();
    assertThat(pairs.size()).isZero();
  }

  @Test
  @DisplayName("같은 쌍은 한 번만 들어가고, 앞에서부터 꺼내며 꺼낸 것은 빼기 전까지 남는다")
  void keepsOrderAndUniqueness() {
    RetryPairs pairs = new RetryPairs(10);
    pairs.addAll(List.of(pair(1), pair(2), pair(1), pair(3)), IGNORED);

    assertThat(pairs.head(2)).containsExactly(pair(1), pair(2));
    assertThat(pairs.size()).isEqualTo(3);
    pairs.remove(pair(1));
    assertThat(pairs.head(5)).containsExactly(pair(2), pair(3));
  }

  @Test
  @DisplayName("재시도 한 차례는 빈 목록에 처음 넣을 때 시작하고, 쌍이 남은 동안은 끝나지 않으며, 다 뺀 뒤 한 번만 끝난다")
  void tracksOneRetryEpisode() {
    RetryPairs pairs = new RetryPairs(10);
    List<String> transitions = new ArrayList<>();
    IntConsumer started = pending -> transitions.add("started " + pending);
    Runnable cleared = () -> transitions.add("cleared");

    pairs.finishIfEmpty(cleared);
    pairs.addAll(List.of(pair(1), pair(2)), started);
    pairs.addAll(List.of(pair(3)), started);
    pairs.remove(pair(1));
    pairs.finishIfEmpty(cleared);
    pairs.remove(pair(2));
    pairs.remove(pair(3));
    pairs.finishIfEmpty(cleared);
    pairs.finishIfEmpty(cleared);
    pairs.addAll(List.of(pair(4)), started);

    assertThat(transitions).containsExactly("started 2", "cleared", "started 1");
  }

  @Test
  @DisplayName("넘쳐 목록을 비운 채 시작한 한 차례는 쌍 수 0으로 시작하고, 다음 끝 판정에서 끝난다")
  void startsEvenWhenOverflowEmptiesList() {
    RetryPairs pairs = new RetryPairs(1);
    List<String> transitions = new ArrayList<>();

    assertThat(
            pairs.addAll(
                List.of(pair(1), pair(2)), pending -> transitions.add("started " + pending)))
        .isTrue();
    pairs.finishIfEmpty(() -> transitions.add("cleared"));

    assertThat(transitions).containsExactly("started 0", "cleared");
  }
}
