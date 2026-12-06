package com.yris.core.auth.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.core.auth.entity.SignupSlackNotifyConfig;
import com.yris.core.testsupport.PostgresDataJpaTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** 회원가입 Slack 알림 스위치 표 — 마이그레이션이 꺼진 한 행을 심고, 두 번째 행은 막는다. */
@PostgresDataJpaTest
class SignupSlackNotifyConfigRepositoryTest {

  @Autowired private SignupSlackNotifyConfigRepository repository;
  @Autowired private JdbcTemplate jdbc;

  @Test
  @DisplayName("마이그레이션이 꺼진 한 행을 심는다")
  void seedsDisabledRow() {
    assertThat(repository.findById(SignupSlackNotifyConfig.ID))
        .hasValueSatisfying(config -> assertThat(config.isEnabled()).isFalse());
    assertThat(repository.count()).isEqualTo(1);
  }

  @Test
  @DisplayName("id 1이 아닌 행은 표가 거부한다")
  void rejectsSecondRow() {
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO signup_slack_notify_config (id, enabled) VALUES (2, true)"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
