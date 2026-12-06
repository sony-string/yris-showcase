package com.yris.admin.auth.controller.external;

import com.yris.admin.auth.dto.api.external.request.LoginRequest;
import com.yris.admin.auth.dto.api.external.response.SessionResponse;
import com.yris.admin.auth.dto.interdomain.command.LoginCommand;
import com.yris.admin.auth.dto.interdomain.result.LoginResult;
import com.yris.admin.auth.service.AdminAuthService;
import com.yris.admin.common.exception.UnauthenticatedException;
import com.yris.admin.common.security.AdminSession;
import com.yris.admin.common.security.AdminSessionCookies;
import com.yris.admin.common.security.AdminSessionState;
import com.yris.admin.common.security.AuthenticatedAdmin;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 세션의 발급·조회·폐기.
 *
 * <p>인증 경로는 버전을 붙이지 않는다 — 세션 쿠키를 발급하고 소비하는 경로라 리소스 버저닝과 수명이 다르다.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

  private final AdminAuthService adminAuthService;
  private final AdminSessionCookies adminSessionCookies;
  private final Clock clock;
  private final Duration sessionTtl;

  public AuthController(
      AdminAuthService adminAuthService,
      AdminSessionCookies adminSessionCookies,
      Clock clock,
      @Value("${yris.admin.session.ttl:P1D}") Duration sessionTtl) {
    this.adminAuthService = adminAuthService;
    this.adminSessionCookies = adminSessionCookies;
    this.clock = clock;
    this.sessionTtl = sessionTtl;
  }

  /**
   * 아이디·비밀번호를 대조하고 세션을 발급한다.
   *
   * <p>JSON 바디만 받는다. 폼 전송은 다른 사이트에서도 보낼 수 있고 브라우저가 그것을 막지 않으므로, 받는 타입을 좁히는 것이 그 경로를 닫는 유일한 수단이다.
   */
  @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
  public SessionResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
    LoginResult result =
        adminAuthService.authenticate(new LoginCommand(request.id().trim(), request.password()));

    AdminSessionState session = AdminSession.issue(http, result.accountId(), clock.instant());
    return new SessionResponse(session.accountId(), session.expiresAt(sessionTtl));
  }

  /**
   * 현재 세션의 계정 ID와 만료 시각.
   *
   * <p>조회해도 만료가 밀리지 않는다 — 발급 시각을 갱신하지 않고 그대로 다시 더할 뿐이다.
   *
   * <p>계정 ID는 세션에서 직접 읽지 않고 인자 리졸버가 넣어 준 값을 쓴다. 후속 스토리의 컨트롤러가 행위자 이름을 얻는 경로와 같은 경로를 이 엔드포인트가 먼저
   * 밟는다.
   */
  @GetMapping("/session")
  public SessionResponse session(@AuthenticatedAdmin String accountId, HttpServletRequest http) {
    AdminSessionState session = AdminSession.read(http).orElseThrow(UnauthenticatedException::new);
    return new SessionResponse(accountId, session.expiresAt(sessionTtl));
  }

  /**
   * 세션을 즉시 폐기한다.
   *
   * <p>세션이 없어도 같은 응답이다 — 로그아웃은 "끊긴 상태로 만든다"는 요청이고 이미 끊겨 있으면 할 일이 없다. 실패로 돌려주면 클라이언트가 재시도할 이유가 없는
   * 자리에서 오류 처리를 하게 된다.
   *
   * <p>삭제 쿠키를 함께 내리는 것이 이 응답의 본체다. 서버 세션만 없애면 브라우저에 식별자가 남는데, 그 쿠키는 스크립트에서 지울 수 없다.
   *
   * <p>로그인과 같은 이유로 JSON 바디만 받는다 — 다른 사이트의 폼이 이 경로로 직접 요청을 보낼 수 있고, 그것을 막는 층이 받는 타입 하나뿐이다.
   */
  @PostMapping(path = "/logout", consumes = MediaType.APPLICATION_JSON_VALUE)
  public ResponseEntity<Void> logout(
      HttpServletRequest http,
      // 값을 읽지 않지만 선언이 필요하다. 이 파라미터가 없으면 프레임워크가 "바디가 반드시 있어야
      // 한다"로 보고, 바디 없는 정상 로그아웃까지 415로 끝난다. 선언해 두면 바디가 없는 요청은 그대로
      // 통과하고 폼 전송처럼 다른 타입의 바디를 실은 요청만 415로 걸린다.
      @RequestBody(required = false) String unusedBody) {
    AdminSession.discard(http);
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, adminSessionCookies.expired().toString())
        .build();
  }
}
