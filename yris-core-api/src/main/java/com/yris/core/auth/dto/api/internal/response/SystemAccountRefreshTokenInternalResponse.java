package com.yris.core.auth.dto.api.internal.response;

import java.time.Instant;

/**
 * {@code POST /v1/internal/system-accounts/{uid}/refresh-tokens} 200 응답 (SPEC-FDH-336-core-be
 * §3.2).
 *
 * <p>필드가 정확히 2개인 것이 계약이다. AT를 싣지 않는다 — 봇 프로세스가 시작할 때 이 RT로 {@code /auth/refresh}를 불러 AT를 받고, 어드민
 * 서버는 AT를 쓰지 않는다(ARCH-FDH-336 LD-3). 쿠키도 브라우저용이라 싣지 않는다.
 *
 * @param refreshToken HS256 JWT 압축 직렬화
 * @param expiresAt ISO-8601 UTC, 초 단위(소수 없음) — JWT {@code exp}와 같은 시각
 */
public record SystemAccountRefreshTokenInternalResponse(String refreshToken, Instant expiresAt) {

  /** 객체를 통째로 로그에 찍어도 RT가 새지 않게 값을 가린다(NFR-1). 응답 본문은 접근자로 직렬화돼 이 문자열과 무관하다. */
  @Override
  public String toString() {
    return "SystemAccountRefreshTokenInternalResponse[refreshToken=[masked], expiresAt="
        + expiresAt
        + "]";
  }
}
