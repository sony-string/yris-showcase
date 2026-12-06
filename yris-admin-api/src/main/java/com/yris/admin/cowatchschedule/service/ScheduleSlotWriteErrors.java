package com.yris.admin.cowatchschedule.service;

import com.yris.admin.cowatchschedule.exception.CowatchScheduleException;
import java.sql.SQLException;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 운영 편성 넣기의 DB 오류 번역(편성표 계약 v2) — 표 제약이 막은 것만 슬러그로 바꾸고, 나머지는 그대로 두어 503 {@code
 * upstream-unavailable}로 나가게 한다.
 *
 * <ul>
 *   <li>23P01(배제 — {@code ex_schedule_slot_overlap}) → 409 {@code cowatch-schedule-slot-overlap}
 *   <li>23514(CHECK) — {@code ck_schedule_slot_half_hour}·{@code ck_schedule_slot_week_start}면 422
 *       {@code cowatch-schedule-start-invalid}, 그 밖({@code ck_schedule_slot_time} — 길이)은 422 {@code
 *       cowatch-schedule-episode-invalid}
 *   <li>23503(외래키) — 작품 키({@code …cowatch_title…})면 422 {@code cowatch-schedule-anime-unavailable},
 *       회차 키면 422 {@code cowatch-schedule-episode-invalid}
 * </ul>
 *
 * <p>SQLSTATE 와 제약 이름은 예외 사슬 안 {@link SQLException}에서 읽는다(Spring·Hibernate 가 어떻게 감쌌든). 제약 이름은
 * PostgreSQL 메시지의 {@code constraint "…"} 조각이다.
 */
final class ScheduleSlotWriteErrors {

  static final String EXCLUSION_VIOLATION = "23P01";
  static final String CHECK_VIOLATION = "23514";
  static final String FOREIGN_KEY_VIOLATION = "23503";

  private static final Pattern CONSTRAINT = Pattern.compile("constraint \"([^\"]+)\"");

  private ScheduleSlotWriteErrors() {}

  /** 표 제약 위반이면 그 슬러그의 예외, 아니면 비어 있다. */
  static Optional<CowatchScheduleException> translate(Throwable failure) {
    Optional<SQLException> sql = sqlException(failure);
    if (sql.isEmpty() || sql.get().getSQLState() == null) {
      return Optional.empty();
    }
    String constraint = constraintName(sql.get().getMessage());
    return switch (sql.get().getSQLState()) {
      case EXCLUSION_VIOLATION -> Optional.of(CowatchScheduleException.slotOverlap());
      case CHECK_VIOLATION ->
          Optional.of(
              constraint.contains("half_hour") || constraint.contains("week_start")
                  ? CowatchScheduleException.startInvalid("startsAt rejected by " + constraint)
                  : CowatchScheduleException.episodeInvalid(
                      "episode range rejected by " + constraint));
      case FOREIGN_KEY_VIOLATION ->
          Optional.of(
              constraint.contains("cowatch_title")
                  ? CowatchScheduleException.animeUnavailable()
                  : CowatchScheduleException.episodeInvalid("episode rejected by " + constraint));
      default -> Optional.empty();
    };
  }

  private static Optional<SQLException> sqlException(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof SQLException sql) {
        return Optional.of(sql);
      }
      if (cause.getCause() == cause) {
        break;
      }
    }
    return Optional.empty();
  }

  /** 메시지의 {@code constraint "이름"} — 없으면 빈 문자열. */
  static String constraintName(String message) {
    if (message == null) {
      return "";
    }
    Matcher matcher = CONSTRAINT.matcher(message);
    return matcher.find() ? matcher.group(1) : "";
  }
}
