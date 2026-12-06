package com.yris.admin.cowatchbot.dto.api.external.response;

import java.time.Instant;

/**
 * 시스템 계정 한 줄 {@code botAccount}(SPEC-FDH-336-admin-be §3.1) — 목록 한 줄이자 만들기 200 본문.
 *
 * @param uid 소문자 정식 표기
 * @param nicknameCode 0 채움 6자리
 * @param createdAt ISO-8601 UTC, 소수 초 0·3·6자리
 * @param bot 감독에 닿지 못했거나 쓰는 봇이 없으면 null(키는 남는다)
 */
public record CowatchBotAccountResponse(
    String uid, String nickname, String nicknameCode, Instant createdAt, Bot bot) {

  /**
   * 그 계정을 쓰는 봇.
   *
   * @param titleKo 지운 작품·작품 읽기 실패면 null
   */
  public record Bot(String botId, String status, String titleKo) {}
}
