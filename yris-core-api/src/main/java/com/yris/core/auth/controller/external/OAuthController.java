package com.yris.core.auth.controller.external;

import com.yris.core.auth.dto.interdomain.command.OAuthCallbackCommand;
import com.yris.core.auth.dto.interdomain.command.OAuthStartCommand;
import com.yris.core.auth.dto.interdomain.result.OAuthCallbackResult;
import com.yris.core.auth.dto.interdomain.result.OAuthStartResult;
import com.yris.core.auth.service.OAuthLoginService;
import com.yris.core.common.AuthProvider;
import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.common.security.AuthCookies;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * OAuth 시작·콜백 — 브라우저가 직접 발신하는 두 경로다.
 *
 * <p>경로가 {@code /auth}인 것은 인증 쿠키({@code state}·티켓·RT)를 발급하기 때문이다(D-36 판단 규칙). FE는 이 쿠키들의 존재조차 다루지
 * 않는다 — 분기 신호는 착지 URL의 {@code ?auth=…} 쿼리다(§6 D-2).
 */
@RestController
@RequestMapping("/auth/oauth")
@RequiredArgsConstructor
public class OAuthController {

  private final OAuthLoginService oauthLoginService;
  private final AuthCookies authCookies;

  @GetMapping("/{provider}")
  public ResponseEntity<Void> start(@PathVariable String provider) {
    OAuthStartResult result =
        oauthLoginService.start(new OAuthStartCommand(activeProvider(provider)));
    return ResponseEntity.status(HttpStatus.FOUND)
        .location(result.authorizationUri())
        .header(HttpHeaders.SET_COOKIE, authCookies.state(result.state()).toString())
        .build();
  }

  /**
   * 콜백 3분기 — 어느 분기든 302 하나로 끝난다.
   *
   * <p>{@code code}·{@code state}를 필수로 선언하지 않은 것은 의도다: 사용자가 인가를 취소하면 provider가 {@code error=}만 붙여
   * 되돌리는데, 그때 400을 내면 브라우저에 JSON이 그대로 뜬다. 누락은 state 대조에서 걸러져 {@code /?auth=error} 착지로 흡수된다.
   */
  @GetMapping("/{provider}/callback")
  public ResponseEntity<Void> callback(
      @PathVariable String provider,
      @RequestParam(required = false) String code,
      @RequestParam(required = false) String state,
      @CookieValue(name = AuthCookies.OAUTH_STATE, required = false) String stateCookie) {
    OAuthCallbackResult result =
        oauthLoginService.callback(
            new OAuthCallbackCommand(activeProvider(provider), code, state, stateCookie));

    ResponseEntity.BodyBuilder response =
        ResponseEntity.status(HttpStatus.FOUND)
            .location(result.redirectUri())
            .header(
                HttpHeaders.SET_COOKIE, authCookies.expired(AuthCookies.OAUTH_STATE).toString());

    if (result.refreshToken() != null) {
      response.header(
          HttpHeaders.SET_COOKIE, authCookies.refreshToken(result.refreshToken()).toString());
    } else if (result.ticket() != null) {
      response.header(HttpHeaders.SET_COOKIE, authCookies.ticket(result.ticket()).toString());
    }
    return response.build();
  }

  /** 1차 마일스톤에 열려 있지 않은 provider는 형식 위반으로 끊는다 — 경로 변수의 허용값 검증이다(SPEC §3의 400 기준). */
  private AuthProvider activeProvider(String provider) {
    return AuthProvider.from(provider)
        .filter(AuthProvider::isActive)
        .orElseThrow(
            () ->
                new InvalidRequestException(
                    "지원하지 않는 provider입니다: provider=%s".formatted(provider)));
  }
}
