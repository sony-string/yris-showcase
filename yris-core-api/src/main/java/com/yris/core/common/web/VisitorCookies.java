package com.yris.core.common.web;

import java.time.Duration;
import java.util.UUID;
import org.springframework.http.ResponseCookie;

/**
 * 방문자 번호 쿠키 {@code yris_vid}의 조립 (ARCH-FDH-12 §5.6).
 *
 * <p>{@link com.yris.core.common.security.AuthCookies}와 나눈 것은 경로 때문이다 — 인증 쿠키는 {@code Path=/auth}
 * 한정이 계약이고, 이 쿠키는 가이드 요청과 챗봇({@code /v1/chat})이 함께 읽어야 해서 {@code Path=/v1}이다. Domain 은 두지 않는다 — 발급한
 * 호스트({@code api.yris.live})에만 실린다.
 *
 * <p>지우는 쿠키는 없다. 로그인·로그아웃·옮기기 어느 때도 번호를 지우지 않는다(SD-25).
 */
public final class VisitorCookies {

  public static final String NAME = "yris_vid";

  private static final String PATH = "/v1";
  private static final String SAME_SITE = "Lax";

  /** 브라우저가 받아 주는 쿠키 수명의 상한(400일) — 더 길게 적어도 브라우저가 잘라 낸다. */
  private static final Duration MAX_AGE = Duration.ofDays(400);

  private VisitorCookies() {}

  /**
   * @param secure 기존 인증 쿠키 설정({@code yris.auth.cookie.secure})과 같은 값 — 로컬 http 에서만 내린다
   */
  public static ResponseCookie issue(UUID visitorId, boolean secure) {
    return ResponseCookie.from(NAME, visitorId.toString())
        .httpOnly(true)
        .secure(secure)
        .sameSite(SAME_SITE)
        .path(PATH)
        .maxAge(MAX_AGE)
        .build();
  }
}
