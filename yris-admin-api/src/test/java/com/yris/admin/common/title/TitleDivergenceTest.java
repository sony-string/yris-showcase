package com.yris.admin.common.title;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 갈림은 두 값이 다 있고 서로 다를 때만이다 — 한쪽이 비면 «아직 없음»이다. */
class TitleDivergenceTest {

  @Test
  @DisplayName("둘 다 있고 다르면 갈림")
  void divergesWhenBothPresentAndDifferent() {
    assertThat(TitleDivergence.diverged("Shingeki no Kyojin", "Attack on Titan")).isTrue();
  }

  @Test
  @DisplayName("같거나 끝 공백만 다르거나 한쪽이 비면 갈림이 아니다")
  void doesNotDivergeOtherwise() {
    assertThat(TitleDivergence.diverged("Attack on Titan", "Attack on Titan")).isFalse();
    assertThat(TitleDivergence.diverged("Attack on Titan ", "Attack on Titan")).isFalse();
    assertThat(TitleDivergence.diverged(null, "Attack on Titan")).isFalse();
    assertThat(TitleDivergence.diverged("Attack on Titan", "  ")).isFalse();
  }
}
