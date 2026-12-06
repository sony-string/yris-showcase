package com.yris.admin.job.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 유형 판별식 — 요청과 진행 상태만으로 결정되는가.
 *
 * <p>판별을 순수 함수로 떼어 둔 값이 여기서 나온다: 네 조합을 DB도 HTTP도 없이 고정할 수 있고, 판별이 바뀌면 발주 전체를 태우지 않고도 그 사실이 드러난다.
 */
class JobTypeResolverTest {

  @Test
  @DisplayName("시작이 1이면 진행 상태와 무관하게 온보딩이다")
  void startAtFirstEpisodeIsAlwaysOnboarding() {
    assertThat(JobTypeResolver.resolve(1, null)).isEqualTo("onboarding");
    assertThat(JobTypeResolver.resolve(1, 7)).as("재온보딩도 온보딩이다").isEqualTo("onboarding");
  }

  @Test
  @DisplayName("구간을 생략하면 성공 이력 유무가 유형을 가른다")
  void omittedRangeSplitsOnHistory() {
    assertThat(JobTypeResolver.resolve(null, null)).isEqualTo("onboarding");
    assertThat(JobTypeResolver.resolve(null, 7)).isEqualTo("incremental");
  }

  /** 「시작 > 1 + 성공 이력 없음」은 상한 검증(상한 1)이 먼저 거절해 여기 오지 않는다. */
  @Test
  @DisplayName("시작이 1보다 크면 증분이다")
  void startAfterFirstEpisodeIsIncremental() {
    assertThat(JobTypeResolver.resolve(8, 7)).isEqualTo("incremental");
  }
}
