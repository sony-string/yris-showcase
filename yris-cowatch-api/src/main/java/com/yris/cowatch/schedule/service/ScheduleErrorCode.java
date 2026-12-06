package com.yris.cowatch.schedule.service;

import com.yris.cowatch.common.exception.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * 편성표 오류 슬러그(편성표 계약). 슬러그·상태는 계약 값 그대로다.
 *
 * <p>작품·회차 오류는 여기 두지 않는다 — 방 만들기와 같은 슬러그({@code anime-not-supported}·{@code
 * episode-range-invalid})를 공통 방 오류로 그대로 낸다. {@code schedule-slot-*}는 방 도메인이 방 만들기에서 던질 수 있게 공개한다.
 */
public enum ScheduleErrorCode implements ErrorCode {
  /** 편성은 회원만 넣는다 — 시스템 계정(봇) 토큰이면 거부한다. */
  SYSTEM_ACCOUNT_FORBIDDEN("system-account-forbidden", HttpStatus.FORBIDDEN, "시스템 계정은 편성할 수 없습니다"),

  /**
   * 30분 단위가 아니거나, 지났거나, 편성 마감({@code yris.schedule.min-lead}) 안이거나, 이번 주 밖이다 — 무엇이 틀렸는지는 가르지 않는다.
   */
  SLOT_START_INVALID("slot-start-invalid", HttpStatus.UNPROCESSABLE_CONTENT, "편성 시작 시각이 올바르지 않습니다"),

  /** 시작 시각의 주에 이미 1개 넣었다. */
  SLOT_LIMIT("slot-limit", HttpStatus.CONFLICT, "이번 주에 이미 편성했습니다"),

  SLOT_OVERLAP("slot-overlap", HttpStatus.CONFLICT, "다른 편성과 시간이 겹칩니다"),

  /** 회원 취소 — 남의 편성이거나 운영 편성이다. */
  SLOT_NOT_OWNER("slot-not-owner", HttpStatus.FORBIDDEN, "내 편성만 취소할 수 있습니다"),

  /** 회원 취소 — 이미 방이 이어졌거나(끝난 방 포함) 취소 마감({@code yris.schedule.cancel-closes-before})이 지났다. */
  SLOT_CANCEL_CLOSED("slot-cancel-closed", HttpStatus.CONFLICT, "지금은 편성을 취소할 수 없습니다"),

  /** 방 만들기 몸통의 편성 ID — 시스템 계정만 넣을 수 있다. 방 도메인이 던진다. */
  SCHEDULE_SLOT_FORBIDDEN(
      "schedule-slot-forbidden", HttpStatus.FORBIDDEN, "편성 방은 시스템 계정만 열 수 있습니다"),

  /** 그런 편성이 없거나, 취소됐거나, 편성 ID가 UUID 꼴이 아니다 — 방 잇기와 회원 취소가 같이 쓴다. */
  SCHEDULE_SLOT_NOT_FOUND("schedule-slot-not-found", HttpStatus.NOT_FOUND, "편성을 찾을 수 없습니다"),

  /** 방 만들기 몸통의 작품·회차 범위가 편성과 다르다. */
  SCHEDULE_SLOT_MISMATCH(
      "schedule-slot-mismatch", HttpStatus.UNPROCESSABLE_CONTENT, "편성과 작품·회차 범위가 다릅니다"),

  /**
   * 지금이 「편성 시작 − 봇 잇기 창({@code yris.schedule.link-opens-before}) ~ 끝 시각」 밖이거나 이어진 방이 마지막 화 완료로 끝났다.
   */
  SCHEDULE_SLOT_NOT_OPEN(
      "schedule-slot-not-open", HttpStatus.UNPROCESSABLE_CONTENT, "지금은 편성 방을 열 수 없습니다");

  private final String slug;
  private final HttpStatus status;
  private final String title;

  ScheduleErrorCode(String slug, HttpStatus status, String title) {
    this.slug = slug;
    this.status = status;
    this.title = title;
  }

  @Override
  public String slug() {
    return slug;
  }

  @Override
  public HttpStatus status() {
    return status;
  }

  @Override
  public String title() {
    return title;
  }
}
