package com.yris.cowatch.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** stub 프로파일과 운영 프로파일의 조합 차단. */
class ProfileCombinationGuardTest {

  private static ApplicationContextRunner runner(String profiles) {
    return new ApplicationContextRunner()
        .withInitializer(context -> context.getEnvironment().setActiveProfiles(profiles.split(",")))
        .withUserConfiguration(ProfileCombinationGuard.class);
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"stub,qa", "stub,prod", "prod,stub"})
  @DisplayName("stub이 qa·prod와 함께 켜지면 기동이 실패한다")
  void rejectsStubWithProduction(String profiles) {
    runner(profiles).run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {"stub", "qa", "prod", "default"})
  @DisplayName("stub 혼자이거나 운영 프로파일 혼자면 뜬다")
  void allowsSingleProfile(String profiles) {
    runner(profiles).run(context -> assertThat(context).hasNotFailed());
  }
}
