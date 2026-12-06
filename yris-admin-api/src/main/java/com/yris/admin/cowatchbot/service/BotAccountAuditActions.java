package com.yris.admin.cowatchbot.service;

/**
 * 봇 시스템 계정 감사 어휘(SPEC-FDH-336-admin-be §3.7 · ARCH-FDH-336 §4) — 대상 종류 {@code bot_account}, 동작 2개.
 *
 * <p>{@code target_id}는 시스템 계정의 {@code yris_core.users.id}, {@code target_label}은 {@code uid}의 소문자
 * 정식 표기다({@link CowatchBotAuditActions} 선례). 회원 열람 기록의 2년 파기는 {@code target_type = users}만 지우므로 이
 * 행은 남는다.
 */
public final class BotAccountAuditActions {

  public static final String TARGET_TYPE = "bot_account";

  public static final String CREATE = "bot_account.create";
  public static final String DELETE = "bot_account.delete";

  private BotAccountAuditActions() {}
}
