package com.yris.cowatch.schedule.service;

import com.yris.cowatch.common.exception.YrisException;
import java.io.Serial;

/** 편성 요청·편성 방 잇기를 거부했음을 알린다. 방 도메인도 방 만들기에서 이 예외를 던진다. */
public class ScheduleException extends YrisException {

  @Serial private static final long serialVersionUID = 1L;

  public ScheduleException(ScheduleErrorCode errorCode) {
    super(errorCode, null);
  }

  /** 회원 토큰이 방 만들기 몸통에 편성 ID를 실었다 — 403 {@code schedule-slot-forbidden}. */
  public static ScheduleException slotForbidden() {
    return new ScheduleException(ScheduleErrorCode.SCHEDULE_SLOT_FORBIDDEN);
  }

  @Override
  public ScheduleErrorCode errorCode() {
    return (ScheduleErrorCode) super.errorCode();
  }
}
