package com.yris.cowatch.common.security;

import com.yris.cowatch.common.profile.DisplayName;
import java.util.UUID;

/**
 * 검증을 통과한 액세스 토큰에서 꺼낸 값.
 *
 * @param userId 토큰의 {@code sub}
 * @param kind 계정 종류
 * @param guestName 비회원이면 토큰이 실어 온 이름과 식별 코드, 그 밖에는 null
 */
public record VerifiedAccessToken(UUID userId, AccountKind kind, DisplayName guestName) {

  /** 회원 토큰. */
  public static VerifiedAccessToken member(UUID userId) {
    return new VerifiedAccessToken(userId, AccountKind.MEMBER, null);
  }

  /** 시스템 계정(봇) 토큰. */
  public static VerifiedAccessToken system(UUID userId) {
    return new VerifiedAccessToken(userId, AccountKind.SYSTEM, null);
  }

  /** 비회원 토큰 — 이름은 그 비회원의 번호로 묶는다. */
  public static VerifiedAccessToken guest(UUID userId, String nickname, String nicknameCode) {
    return new VerifiedAccessToken(
        userId, AccountKind.GUEST, new DisplayName(userId, nickname, nicknameCode));
  }

  /** 어드민이 만든 봇 시스템 계정인지. */
  public boolean systemAccount() {
    return kind == AccountKind.SYSTEM;
  }

  /** 비회원인지. */
  public boolean guest() {
    return kind == AccountKind.GUEST;
  }
}
