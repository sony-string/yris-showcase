package com.yris.admin.cowatchbot.service;

import java.util.List;

/**
 * 같이보기 시계 봇 감사 어휘(SPEC-FDH-307-admin-be §3.8 · LD-21) — 대상 종류 {@code cowatch_bot}, 동작 5개.
 *
 * <p>{@code target_id}는 봇 계정의 {@code yris_core.users.id}, {@code target_label}은 봇 계정 {@code
 * userUid}의 소문자 정식 표기다({@code MemberAuditActions} 선례). 감독이 2xx 를 준 조작만 남긴다.
 */
public final class CowatchBotAuditActions {

  public static final String TARGET_TYPE = "cowatch_bot";

  public static final String CREATE = "cowatch_bot.create";
  public static final String RUN = "cowatch_bot.run";
  public static final String STOP = "cowatch_bot.stop";
  public static final String UPDATE = "cowatch_bot.update";
  public static final String DELETE = "cowatch_bot.delete";

  public static final List<String> ALL = List.of(CREATE, RUN, STOP, UPDATE, DELETE);

  private CowatchBotAuditActions() {}
}
