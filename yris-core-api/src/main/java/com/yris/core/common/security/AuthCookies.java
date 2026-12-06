package com.yris.core.common.security;

import com.yris.core.common.token.GuestTokenProperties;
import com.yris.core.common.token.TokenProperties;
import java.time.Duration;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * 인증 쿠키 4종의 조립 — RT · 티켓 · OAuth {@code state} · 비회원.
 *
 * <p>속성이 넷 다 같다: httpOnly · Secure · {@code SameSite=Lax} · {@code Path=/auth}. {@code Path}가 인증
 * 경로로 한정되므로 일반 API 요청에 쿠키가 딸려 가지 않고, 버저닝 비대상 분리 경로라 v2 전환이 쿠키 마이그레이션을 부르지도 않는다(D-36).
 *
 * <p>common에 있는 이유: 삭제 쿠키를 <b>오류 응답에도</b> 실어야 해서(403 {@code reconsent-required} + 재동의 티켓) 서비스와
 * 컨트롤러가 함께 쓴다. 어느 한쪽 레이어에 두면 다른 쪽이 레이어 규칙을 넘어 참조하게 된다.
 */
@Component
public class AuthCookies {

  public static final String REFRESH_TOKEN = "yris_rt";
  public static final String TICKET = "yris_ticket";
  public static final String OAUTH_STATE = "yris_oauth_state";

  /**
   * 비회원 쿠키 — 같은 브라우저를 같은 비회원으로 되돌리는 유일한 원천이다. 회원 RT와 이름을 가르는 것은 두 재발급 경로가 서로의 쿠키를 읽지 않게 하려는 것이다: 회원
   * 로그인·로그아웃은 이 쿠키를 건드리지 않아 로그아웃하면 같은 비회원으로 돌아간다.
   */
  public static final String GUEST = "yris_grt";

  /** 인증 쿠키가 실려 가는 유일한 경로 — auth.md의 "Path는 인증 경로로 한정". */
  private static final String PATH = "/auth";

  private static final String SAME_SITE = "Lax";

  private final TokenProperties tokenProperties;
  private final GuestTokenProperties guestTokenProperties;
  private final CookieProperties cookieProperties;

  public AuthCookies(
      TokenProperties tokenProperties,
      GuestTokenProperties guestTokenProperties,
      CookieProperties cookieProperties) {
    this.tokenProperties = tokenProperties;
    this.guestTokenProperties = guestTokenProperties;
    this.cookieProperties = cookieProperties;
  }

  public ResponseCookie refreshToken(String value) {
    return build(REFRESH_TOKEN, value, tokenProperties.refreshTokenTtl());
  }

  public ResponseCookie ticket(String value) {
    return build(TICKET, value, tokenProperties.ticketTtl());
  }

  public ResponseCookie state(String value) {
    return build(OAUTH_STATE, value, cookieProperties.stateTtl());
  }

  public ResponseCookie guest(String value) {
    return build(GUEST, value, guestTokenProperties.ttl());
  }

  /** 삭제 쿠키 — 값 없이 {@code Max-Age=0}. 속성이 발급분과 같아야 브라우저가 같은 쿠키로 인식해 지운다. */
  public ResponseCookie expired(String name) {
    return build(name, "", Duration.ZERO);
  }

  private ResponseCookie build(String name, String value, Duration maxAge) {
    return ResponseCookie.from(name, value)
        .httpOnly(true)
        .secure(cookieProperties.secure())
        .sameSite(SAME_SITE)
        .path(PATH)
        .maxAge(maxAge)
        .build();
  }
}
