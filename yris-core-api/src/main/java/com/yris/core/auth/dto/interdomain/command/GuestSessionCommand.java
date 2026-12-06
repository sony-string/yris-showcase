package com.yris.core.auth.dto.interdomain.command;

import com.yris.core.common.Language;

/**
 * 비회원 토큰 발급 입력.
 *
 * @param guestToken 비회원 쿠키 값. 없으면 {@code null}
 * @param ageConfirmed 본문의 만 14세 이상 확인 — 새 비회원을 만들 때만 본다
 * @param nicknameLanguage {@code Accept-Language}에서 해석한 발급 이름의 언어
 * @param client 운영 기록과 발급 제한이 쓰는 접속 정보
 */
public record GuestSessionCommand(
    String guestToken, boolean ageConfirmed, Language nicknameLanguage, Client client) {

  /**
   * 접속 정보 — 운영 기록 한 줄과 IP별 발급 제한에만 쓰고 저장하지 않는다.
   *
   * @param ip 호출자 IP. 알 수 없으면 {@code null}이고 그때는 발급 제한을 세지 않는다
   * @param userAgent {@code User-Agent} 헤더 원문. 없으면 {@code null}
   */
  public record Client(String ip, String userAgent) {}
}
