package com.yris.admin.cowatchbot.dto.interdomain.result;

import java.time.Instant;
import java.util.UUID;

/**
 * 시스템 계정 한 줄(SPEC-FDH-336-admin-be §3.1 {@code botAccount}).
 *
 * @param nickname 저장값 그대로 — 공백·제어 문자도 그대로
 * @param nicknameCode 0 채움 6자리
 * @param createdAt {@code users.created_at}(마이크로초)
 * @param bot 그 계정을 쓰는 감독 봇 — 감독에 닿지 못했거나 쓰는 봇이 없으면 null. 만들기 응답은 늘 null
 */
public record BotAccountResult(
    UUID uid, String nickname, String nicknameCode, Instant createdAt, Bot bot) {

  /**
   * 그 계정을 쓰는 봇.
   *
   * @param status {@code OFF}·{@code OPENING}·{@code RUNNING}
   * @param titleKo 봇 설정 작품의 이름 — 지운 작품·작품 읽기 실패면 null
   */
  public record Bot(UUID botId, String status, String titleKo) {}
}
