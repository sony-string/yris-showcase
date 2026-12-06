package com.yris.core.auth.dto.interdomain.result;

import java.time.Instant;

/**
 * 시스템 계정 첫 RT 발급 결과 — RT와 그 만료 시각뿐이다. AT는 없다(ARCH-FDH-336 LD-3).
 *
 * @param refreshToken 회원과 같은 키·수명·{@code jti} 규칙의 RT
 * @param expiresAt RT {@code exp}와 같은 시각 — 초 단위로 자른 값이다
 */
public record SystemAccountRefreshTokenResult(String refreshToken, Instant expiresAt) {

  /** 객체를 통째로 로그에 찍어도 RT가 새지 않게 값을 가린다(NFR-1 — 기록에 토큰 값 0건). */
  @Override
  public String toString() {
    return "SystemAccountRefreshTokenResult[refreshToken=[masked], expiresAt=" + expiresAt + "]";
  }
}
