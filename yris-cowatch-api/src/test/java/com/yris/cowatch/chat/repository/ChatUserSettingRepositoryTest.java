package com.yris.cowatch.chat.repository;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** 클린챗 설정 테이블 {@code chat_user_setting} — SPEC-FDH-240-cleanbot-api §5.2. */
@PostgresDataJpaTest
class ChatUserSettingRepositoryTest {

  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000002");

  @Autowired JdbcTemplate jdbc;

  @Test
  @DisplayName("계정마다 행은 하나다 — 같은 user_id의 두 번째 행은 넣을 수 없다")
  void allowsOneRowPerUser() {
    jdbc.update(
        "INSERT INTO chat_user_setting (user_id, cleanbot_enabled, updated_at) VALUES (?, false, now())",
        USER);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO chat_user_setting (user_id, cleanbot_enabled, updated_at)"
                        + " VALUES (?, true, now())",
                    USER))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("켜짐 여부와 변경 시각은 비울 수 없다")
  void requiresValues() {
    assertThatThrownBy(
            () -> jdbc.update("INSERT INTO chat_user_setting (user_id) VALUES (?)", USER))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
