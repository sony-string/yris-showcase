package com.yris.core.auth.dto.interdomain.result;

import java.net.URI;

/**
 * OAuth 콜백 3분기의 결과 (ARCH §9 ①).
 *
 * <p>착지 URL을 서비스가 완성해 돌려준다 — 컨트롤러는 302와 쿠키만 조립한다. 분기 신호가 쿼리 문자열(`?auth=…`)이라 URL 조립과 분기 판정을 갈라 두면 두
 * 곳이 같은 어휘를 각자 알아야 하기 때문이다.
 *
 * @param outcome 어느 분기인지 — 컨트롤러의 쿠키 선택이 이 값으로 갈린다
 * @param redirectUri FE 착지 URL(쿼리 포함)
 * @param refreshToken 즉시 로그인(ⓐ)에서만 채워진다
 * @param ticket 가입(ⓑ)·재동의(ⓒ)에서만 채워진다
 */
public record OAuthCallbackResult(
    Outcome outcome, URI redirectUri, String refreshToken, String ticket) {

  /** 실패는 원인을 나누지 않는다 — 착지도 {@code /?auth=error} 단일 값이다(2b 확정, Figma Flow ④ 정합). */
  public enum Outcome {
    LOGGED_IN,
    CONSENT_REQUIRED,
    RECONSENT_REQUIRED,
    FAILED
  }

  public static OAuthCallbackResult loggedIn(URI redirectUri, String refreshToken) {
    return new OAuthCallbackResult(Outcome.LOGGED_IN, redirectUri, refreshToken, null);
  }

  public static OAuthCallbackResult consentRequired(URI redirectUri, String ticket) {
    return new OAuthCallbackResult(Outcome.CONSENT_REQUIRED, redirectUri, null, ticket);
  }

  public static OAuthCallbackResult reconsentRequired(URI redirectUri, String ticket) {
    return new OAuthCallbackResult(Outcome.RECONSENT_REQUIRED, redirectUri, null, ticket);
  }

  public static OAuthCallbackResult failed(URI redirectUri) {
    return new OAuthCallbackResult(Outcome.FAILED, redirectUri, null, null);
  }
}
