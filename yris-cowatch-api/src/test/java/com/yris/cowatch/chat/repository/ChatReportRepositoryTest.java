package com.yris.cowatch.chat.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.cowatch.testsupport.PostgresDataJpaTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@PostgresDataJpaTest
class ChatReportRepositoryTest {

  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final String MESSAGE = "m_0192b3c4d5e67a8b9c0d1e2f3a4b5c6d";
  private static final UUID AUTHOR = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID REPORTER = UUID.fromString("00000000-0000-7000-8000-000000000001");

  @Autowired ChatReportRepository reports;
  @Autowired JdbcTemplate jdbc;

  @ParameterizedTest(name = "{0} = {1}")
  @CsvSource({"window_ms, 999", "window_ms, 86400001", "max_count, 0", "max_count, 1001"})
  @DisplayName("케이스 30 — 허용 범위 밖 설정 값은 제약 위반으로 저장되지 않는다")
  void rejectsOutOfRangeLimit(String column, int value) {
    assertThatThrownBy(
            () ->
                jdbc.update("UPDATE chat_report_limit SET " + column + " = ? WHERE id = 1", value))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("설정 행은 둘째를 넣을 수 없다")
  void rejectsSecondLimitRow() {
    assertThatThrownBy(() -> jdbc.update("INSERT INTO chat_report_limit VALUES (2, 0, 0)")) // [비공개] 운영 값은 공개 저장소에서 제외
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @DisplayName("같은 (메시지, 신고자)는 한 행만 들어가고 둘째 저장은 0행이다")
  void insertsOncePerMessageAndReporter() {
    assertThat(reports.insertIgnoringDuplicate(ROOM, MESSAGE, AUTHOR, REPORTER, "SPOILER", null))
        .isEqualTo(1);
    assertThat(reports.insertIgnoringDuplicate(ROOM, MESSAGE, AUTHOR, REPORTER, "ABUSE", null))
        .isZero();

    assertThat(reports.findAll())
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.getReason()).isEqualTo("SPOILER");
              assertThat(row.getReasonText()).isNull();
              assertThat(row.getCreatedAt()).isNotNull();
            });
    assertThat(reports.existsByMessageIdAndReporterUserId(MESSAGE, REPORTER)).isTrue();
  }

  @Test
  @DisplayName("신고 제한은 기준 시각 뒤에 접수된 이 신고자의 행만 센다")
  void countsRecentRowsOfReporter() {
    reports.insertIgnoringDuplicate(ROOM, MESSAGE, AUTHOR, REPORTER, "OTHER", "직접 입력");
    reports.insertIgnoringDuplicate(
        ROOM, "m_0192b3c4d5e67a8b9c0d1e2f3a4b5c6e", AUTHOR, AUTHOR, "FLOOD", null);

    Instant minuteAgo = Instant.now().minusSeconds(60);

    assertThat(reports.countByReporterUserIdAndCreatedAtAfter(REPORTER, minuteAgo)).isEqualTo(1);
    assertThat(
            reports.countByReporterUserIdAndCreatedAtAfter(REPORTER, Instant.now().plusSeconds(1)))
        .isZero();
  }
}
