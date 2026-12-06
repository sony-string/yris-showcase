package com.yris.cowatch.chat.repository;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@PostgresDataJpaTest
class FloodConfigRepositoryTest {

  @Autowired JdbcTemplate jdbc;

  @ParameterizedTest(name = "{0} = {1}")
  @CsvSource({"window_ms, 999", "window_ms, 60001", "max_count, 0", "max_count, 101"})
  @DisplayName("허용 범위 밖 값은 제약 위반으로 저장되지 않는다")
  void rejectsOutOfRange(String column, int value) {
    assertThatThrownBy(
            () ->
                jdbc.update("UPDATE chat_flood_config SET " + column + " = ? WHERE id = 1", value))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("두 번째 행은 넣을 수 없다")
  void rejectsSecondRow() {
    assertThatThrownBy(() -> jdbc.update("INSERT INTO chat_flood_config VALUES (2, 0, 0)")) // [비공개] 운영 값은 공개 저장소에서 제외
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
