package com.yris.admin.cowatchschedule.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import java.sql.SQLException;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;

/** 운영 편성 넣기의 DB 오류 번역 — SQLSTATE·제약 이름(cowatch-api V21)으로 슬러그를 고른다. */
class ScheduleSlotWriteErrorsTest {

  /** Spring·Hibernate 가 감싼 꼴 — 예외 사슬 맨 아래가 드라이버의 {@link SQLException}이다. */
  private static RuntimeException wrapped(String sqlState, String message) {
    return new DataIntegrityViolationException(
        "could not execute statement",
        new IllegalStateException("hibernate", new SQLException(message, sqlState)));
  }

  private static final String CHECK =
      "ERROR: new row for relation \"schedule_slot\" violates check constraint ";
  private static final String FOREIGN_KEY =
      "ERROR: insert or update on table \"schedule_slot\" violates foreign key constraint ";

  static Stream<Arguments> constraintViolations() {
    return Stream.of(
        Arguments.of(
            "23P01",
            "ERROR: conflicting key value violates exclusion constraint \"ex_schedule_slot_overlap\"",
            ErrorCode.COWATCH_SCHEDULE_SLOT_OVERLAP),
        Arguments.of(
            "23514",
            CHECK + "\"ck_schedule_slot_half_hour\"",
            ErrorCode.COWATCH_SCHEDULE_START_INVALID),
        Arguments.of(
            "23514",
            CHECK + "\"ck_schedule_slot_week_start\"",
            ErrorCode.COWATCH_SCHEDULE_START_INVALID),
        Arguments.of(
            "23514",
            CHECK + "\"ck_schedule_slot_time\"",
            ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID),
        Arguments.of(
            "23503",
            FOREIGN_KEY + "\"schedule_slot_cowatch_title_id_fkey\"",
            ErrorCode.COWATCH_SCHEDULE_ANIME_UNAVAILABLE),
        Arguments.of(
            "23503",
            FOREIGN_KEY + "\"schedule_slot_start_cowatch_episode_id_fkey\"",
            ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID),
        Arguments.of(
            "23503",
            FOREIGN_KEY + "\"schedule_slot_end_cowatch_episode_id_fkey\"",
            ErrorCode.COWATCH_SCHEDULE_EPISODE_INVALID));
  }

  @ParameterizedTest(name = "[{index}] {0} → {2}")
  @MethodSource("constraintViolations")
  @DisplayName("표 제약 위반은 그 슬러그로")
  void translatesConstraintViolations(String sqlState, String message, ErrorCode expected) {
    assertThat(ScheduleSlotWriteErrors.translate(wrapped(sqlState, message)))
        .get()
        .extracting(CowatchScheduleException::getErrorCode)
        .isEqualTo(expected);
  }

  @ParameterizedTest(name = "[{index}] {0}")
  @CsvSource(
      delimiter = '|',
      textBlock =
          """
          42501 | ERROR: permission denied for table schedule_slot
          23505 | ERROR: duplicate key value violates unique constraint "schedule_slot_pkey"
          08006 | connection failure
          """)
  @DisplayName("그 밖(권한 거부·PK 겹침·연결 끊김)은 번역하지 않는다 — 503 으로 나간다")
  void leavesOthers(String sqlState, String message) {
    assertThat(ScheduleSlotWriteErrors.translate(wrapped(sqlState, message))).isEmpty();
  }

  @Test
  @DisplayName("사슬에 SQLException 이 없으면 번역하지 않는다")
  void withoutSqlException() {
    assertThat(ScheduleSlotWriteErrors.translate(new DataAccessResourceFailureException("down")))
        .isEmpty();
  }
}
