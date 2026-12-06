package com.yris.cowatch.presence.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PresencePropertiesTest {

  private static final Validator VALIDATOR =
      Validation.buildDefaultValidatorFactory().getValidator();

  @Test
  @DisplayName("재구축 기준이 죽은 서버 기준보다 짧으면 통과한다")
  void acceptsRebuildBeforeDead() {
    var heartbeat =
        new PresenceProperties.Heartbeat(
            Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofSeconds(20));

    assertThat(VALIDATOR.validate(heartbeat)).isEmpty();
  }

  @Test
  @DisplayName("재구축 기준이 죽은 서버 기준과 같거나 길면 위반이다 — 서버 사이 시계 오차 여유가 없어진다")
  void rejectsRebuildNotBeforeDead() {
    var heartbeat =
        new PresenceProperties.Heartbeat(
            Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofSeconds(30));

    assertThat(VALIDATOR.validate(heartbeat)).hasSize(1);
  }
}
