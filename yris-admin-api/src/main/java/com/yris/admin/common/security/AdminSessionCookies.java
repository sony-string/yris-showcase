package com.yris.admin.common.security;

import java.time.Duration;
import org.springframework.http.ResponseCookie;

/**
 * 세션 쿠키를 앱이 직접 쓰는 유일한 자리 — 삭제 쿠키다.
 *
 * <p>발급은 서블릿 컨테이너가 하지만 폐기는 하지 않는다. {@code invalidate()}는 서버 쪽 세션만 없애고 브라우저에 남은 쿠키는 그대로 두므로, 지우는 쿠키는
 * 앱이 내보내야 한다.
 *
 * <p>속성값은 컨테이너가 발급에 쓰는 설정 키를 그대로 다시 읽어 온다. 이름·{@code Path}·{@code Secure}·{@code SameSite}가 발급분과
 * 하나라도 다르면 브라우저가 다른 쿠키로 보고 원본을 남긴다.
 */
public class AdminSessionCookies {

  private final String name;
  private final String path;
  private final boolean secure;
  private final String sameSite;

  public AdminSessionCookies(String name, String path, boolean secure, String sameSite) {
    this.name = name;
    this.path = path;
    this.secure = secure;
    this.sameSite = sameSite;
  }

  /** 값 없이 {@code Max-Age=0}인 삭제 쿠키. */
  public ResponseCookie expired() {
    return ResponseCookie.from(name, "")
        .httpOnly(true)
        .secure(secure)
        .sameSite(sameSite)
        .path(path)
        .maxAge(Duration.ZERO)
        .build();
  }
}
