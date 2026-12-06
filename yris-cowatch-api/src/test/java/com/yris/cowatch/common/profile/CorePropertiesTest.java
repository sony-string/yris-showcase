package com.yris.cowatch.common.profile;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** core 내부 주소 설정 — 비었거나 절대 http(s) 주소가 아니면 기동이 실패한다. */
class CorePropertiesTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(Enabled.class);

  @ParameterizedTest(name = "[{0}]")
  @ValueSource(
      strings = {
        "",
        "   ",
        "localhost:8081",
        "core-api.example.internal",
        "ftp://core:8081",
        "http://",
        "http:///v1"
      })
  @DisplayName("빈 값·스킴 없는 값·http(s) 아닌 스킴·호스트 없는 값이면 기동이 실패한다")
  void rejectsInvalidAddress(String value) {
    runner
        .withPropertyValues("yris.core.internal-base-url=" + value)
        .run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "http://core-api.example.internal:8081",
        "http://localhost:8081/",
        "https://core.example.com"
      })
  @DisplayName("스킴과 호스트가 있는 http(s) 주소면 뜬다")
  void acceptsAbsoluteAddress(String value) {
    runner
        .withPropertyValues("yris.core.internal-base-url=" + value)
        .run(
            context ->
                assertThat(context.getBean(CoreProperties.class).internalBaseUrl())
                    .isEqualTo(value));
  }

  @Test
  @DisplayName("값이 아예 없어도 기동이 실패한다")
  void rejectsMissingAddress() {
    runner.run(context -> assertThat(context).hasFailed());
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(CoreProperties.class)
  static class Enabled {}
}
