package com.yris.cowatch.slacknotify.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.slacknotify.entity.SlackNotifyConfig;
import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@PostgresDataJpaTest
class SlackNotifyConfigRepositoryTest {

  @Autowired SlackNotifyConfigRepository repository;
  @Autowired JdbcTemplate jdbc;

  @Test
  @DisplayName("마이그레이션이 스위치가 모두 꺼진 한 행을 넣는다")
  void seedsDisabledRow() {
    SlackNotifyConfig config = repository.findById(SlackNotifyConfig.ID).orElseThrow();

    assertThat(config.isChatEnabled()).isFalse();
    assertThat(config.isRoomEnabled()).isFalse();
    assertThat(config.isJoinEnabled()).isFalse();
  }

  @Test
  @DisplayName("어드민이 켠 칸만 켜진 값으로 읽는다")
  void readsEachSwitch() {
    jdbc.update("UPDATE slack_notify_config SET room_enabled = true WHERE id = 1");

    SlackNotifyConfig config = repository.findById(SlackNotifyConfig.ID).orElseThrow();
    assertThat(config.isChatEnabled()).isFalse();
    assertThat(config.isRoomEnabled()).isTrue();
    assertThat(config.isJoinEnabled()).isFalse();
  }

  @Test
  @DisplayName("두 번째 행은 넣을 수 없다")
  void rejectsSecondRow() {
    assertThatThrownBy(
            () -> jdbc.update("INSERT INTO slack_notify_config VALUES (2, true, true, true)"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
