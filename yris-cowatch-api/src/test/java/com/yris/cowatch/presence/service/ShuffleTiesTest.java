package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.presence.repository.Candidate;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShuffleTiesTest {

  private static final UUID A = UUID.fromString("00000000-0000-7000-8000-00000000000a");
  private static final UUID B = UUID.fromString("00000000-0000-7000-8000-00000000000b");
  private static final UUID C = UUID.fromString("00000000-0000-7000-8000-00000000000c");
  private static final UUID D = UUID.fromString("00000000-0000-7000-8000-00000000000d");

  @Test
  @DisplayName("점수가 모두 다르면 입장 순서 그대로다")
  void keepsDistinctScores() {
    List<Candidate> candidates =
        List.of(new Candidate(A, 1), new Candidate(B, 2), new Candidate(C, 3));

    assertThat(HostDelegation.shuffleTies(candidates, new Random(7920))).containsExactly(A, B, C);
  }

  @Test
  @DisplayName("같은 점수 묶음 안만 섞고 묶음끼리의 순서는 그대로다")
  void shufflesOnlyWithinTies() {
    List<Candidate> candidates =
        List.of(new Candidate(A, 1), new Candidate(B, 2), new Candidate(C, 2), new Candidate(D, 3));

    for (long seed = 1; seed <= 50; seed++) {
      List<UUID> order = HostDelegation.shuffleTies(candidates, new Random(seed * 7919));
      assertThat(order.getFirst()).isEqualTo(A);
      assertThat(order.subList(1, 3)).containsExactlyInAnyOrder(B, C);
      assertThat(order.getLast()).isEqualTo(D);
    }
  }

  @Test
  @DisplayName("같은 시드면 같은 순서이고, 시드에 따라 동점 묶음의 첫 사람이 달라진다")
  void dependsOnSeed() {
    List<Candidate> candidates = List.of(new Candidate(B, 5), new Candidate(C, 5));

    assertThat(HostDelegation.shuffleTies(candidates, new Random(7))).containsExactly(B, C);
    assertThat(HostDelegation.shuffleTies(candidates, new Random(7920))).containsExactly(C, B);
  }
}
