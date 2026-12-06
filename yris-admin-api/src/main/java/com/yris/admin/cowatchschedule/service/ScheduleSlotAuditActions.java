package com.yris.admin.cowatchschedule.service;

/**
 * 운영 편성 감사 어휘 — 대상 종류 {@code schedule_slot}, 동작 2개.
 *
 * <p>{@code target_id}는 비운다 — 편성 ID 가 UUID 라 {@code BIGINT} 칸에 들지 않는다. {@code target_label}이 편성 ID
 * 의 소문자 정식 표기다.
 */
public final class ScheduleSlotAuditActions {

  public static final String TARGET_TYPE = "schedule_slot";

  public static final String CREATE = "schedule_slot.create";
  public static final String CANCEL = "schedule_slot.cancel";

  private ScheduleSlotAuditActions() {}
}
