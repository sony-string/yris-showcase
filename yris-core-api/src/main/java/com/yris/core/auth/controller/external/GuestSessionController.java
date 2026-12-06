package com.yris.core.auth.controller.external;

import com.yris.core.auth.dto.api.external.request.GuestSessionRequest;
import com.yris.core.auth.dto.api.external.response.AccessTokenResponse;
import com.yris.core.auth.dto.interdomain.command.GuestSessionCommand;
import com.yris.core.auth.dto.interdomain.result.GuestSessionResult;
import com.yris.core.auth.service.GuestSessionService;
import com.yris.core.common.ratelimit.IpKeyResolver;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.web.AcceptLanguages;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 비회원 토큰 발급 — 같이보기 방에 비회원으로 참여하기 위한 AT를 준다. 비회원 쿠키를 심고 읽는 경로라 {@code /auth} 아래다.
 *
 * <p>회원 쿠키({@code yris_rt})를 읽지 않는다. 회원이 이 경로를 불러도 회원 세션은 그대로이고, 회원 재발급도 이 쿠키를 읽지 않는다.
 */
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class GuestSessionController {

  private final GuestSessionService guestSessionService;
  private final AuthCookies authCookies;
  private final IpKeyResolver ipKeyResolver;

  /**
   * 비회원 AT 발급 — 쿠키가 살아 있으면 같은 비회원, 없으면 나이 확인을 받고 새 비회원이다.
   *
   * <p>본문은 새로 만들 때만 필요해 생략할 수 있다. 쿠키가 있는지 모르는 클라이언트(확장)는 본문 없이 먼저 불러 보고, 400 {@code
   * age-confirmation-required}면 아직 비회원이 아니라는 뜻으로 읽는다.
   */
  @PostMapping("/guest")
  public ResponseEntity<AccessTokenResponse> issue(
      @CookieValue(name = AuthCookies.GUEST, required = false) String guestToken,
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
      @RequestHeader(name = HttpHeaders.USER_AGENT, required = false) String userAgent,
      @RequestBody(required = false) GuestSessionRequest request,
      HttpServletRequest servletRequest) {
    GuestSessionResult result =
        guestSessionService.issue(
            new GuestSessionCommand(
                guestToken,
                request != null && Boolean.TRUE.equals(request.ageConfirmed()),
                AcceptLanguages.languageOf(acceptLanguage),
                new GuestSessionCommand.Client(
                    ipKeyResolver.resolve(servletRequest).orElse(null), userAgent)));
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, authCookies.guest(result.guestToken()).toString())
        .body(new AccessTokenResponse(result.accessToken()));
  }
}
