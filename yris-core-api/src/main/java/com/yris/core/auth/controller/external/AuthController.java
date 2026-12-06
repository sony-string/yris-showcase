package com.yris.core.auth.controller.external;

import com.yris.core.auth.dto.api.external.request.ConsentSubmissionRequest;
import com.yris.core.auth.dto.api.external.request.ConsentSubmissionRequest.ProfileSubmission;
import com.yris.core.auth.dto.api.external.response.AccessTokenResponse;
import com.yris.core.auth.dto.interdomain.command.LogoutCommand;
import com.yris.core.auth.dto.interdomain.command.ReconsentCommand;
import com.yris.core.auth.dto.interdomain.command.RefreshCommand;
import com.yris.core.auth.dto.interdomain.command.SignupCommand;
import com.yris.core.auth.dto.interdomain.command.SubmittedConsentCommand;
import com.yris.core.auth.dto.interdomain.command.WithdrawCommand;
import com.yris.core.auth.dto.interdomain.result.RefreshResult;
import com.yris.core.auth.dto.interdomain.result.SessionResult;
import com.yris.core.auth.service.AuthService;
import com.yris.core.common.exception.InvalidRequestException;
import com.yris.core.common.observability.UsageEvent;
import com.yris.core.common.observability.UsageEventType;
import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.security.AuthCookies;
import com.yris.core.common.security.AuthenticatedUser;
import com.yris.core.common.web.AcceptLanguages;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 가입·재동의 확정과 세션 수명주기 — RT 쿠키를 발급·소비하는 경로라 전부 {@code /auth}다(D-36 판단 규칙).
 *
 * <p>가입·재동의 성공이 200이 아니라 <b>204 + 쿠키</b>인 것은 계약이다: AT를 여기서 내주지 않고 FE가 이어서 부팅 refresh로 받는다(ARCH §9
 * ①).
 */
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

  private final AuthService authService;
  private final AuthCookies authCookies;

  /**
   * 가입 확정 — {@code Accept-Language}는 <b>여기(웹 경계)에서만</b> 읽는다.
   *
   * <p>헤더가 발급 이름의 언어와 프로필 국가의 원천이다. 서비스는 해석 결과만 받으므로 파싱 규칙이 프로필 조회와 두 벌로 갈리지 않는다.
   */
  @PostMapping("/signup")
  public ResponseEntity<Void> signup(
      @CookieValue(name = AuthCookies.TICKET, required = false) String ticket,
      @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
      @Valid @RequestBody ConsentSubmissionRequest request) {
    SessionResult result =
        authService.signup(
            new SignupCommand(ticket, consents(request), profile(request, acceptLanguage)));
    return sessionEstablished(result);
  }

  @PostMapping("/reconsent")
  public ResponseEntity<Void> reconsent(
      @CookieValue(name = AuthCookies.TICKET, required = false) String ticket,
      @CookieValue(name = AuthCookies.REFRESH_TOKEN, required = false) String refreshToken,
      @Valid @RequestBody ConsentSubmissionRequest request) {
    SessionResult result =
        authService.reconsent(new ReconsentCommand(ticket, refreshToken, consents(request)));
    UsageEvents.record(UsageEvent.of(UsageEventType.ACCOUNT_RECONSENT).loggedIn(true));
    return sessionEstablished(result);
  }

  @PostMapping("/refresh")
  public ResponseEntity<AccessTokenResponse> refresh(
      @CookieValue(name = AuthCookies.REFRESH_TOKEN, required = false) String refreshToken) {
    RefreshResult result = authService.refresh(new RefreshCommand(refreshToken));
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, authCookies.refreshToken(result.refreshToken()).toString())
        .body(new AccessTokenResponse(result.accessToken()));
  }

  @PostMapping("/logout")
  public ResponseEntity<Void> logout(
      @CookieValue(name = AuthCookies.REFRESH_TOKEN, required = false) String refreshToken) {
    authService.logout(new LogoutCommand(refreshToken));
    UsageEvents.record(UsageEvent.of(UsageEventType.ACCOUNT_LOGOUT).loggedIn(false));
    return sessionCleared();
  }

  @DeleteMapping("/me")
  public ResponseEntity<Void> withdraw(
      @AuthenticatedUser Long userId,
      @CookieValue(name = AuthCookies.REFRESH_TOKEN, required = false) String refreshToken) {
    authService.withdraw(new WithdrawCommand(userId, refreshToken));
    UsageEvents.record(UsageEvent.of(UsageEventType.ACCOUNT_DELETE));
    return sessionCleared();
  }

  /** 로그인 성립 — 새 RT를 심고 소비된 티켓 쿠키를 지운다. */
  private ResponseEntity<Void> sessionEstablished(SessionResult result) {
    return ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, authCookies.refreshToken(result.refreshToken()).toString())
        .header(HttpHeaders.SET_COOKIE, authCookies.expired(AuthCookies.TICKET).toString())
        .build();
  }

  /** 세션 종료 — 로그아웃·탈퇴가 같은 응답이다(auth.md 탈퇴 시 세션 무효화는 로그아웃과 동일). */
  private ResponseEntity<Void> sessionCleared() {
    return ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, authCookies.expired(AuthCookies.REFRESH_TOKEN).toString())
        .build();
  }

  private List<SubmittedConsentCommand> consents(ConsentSubmissionRequest request) {
    return request.consents().stream()
        .map(item -> new SubmittedConsentCommand(item.policySlug(), item.version()))
        .toList();
  }

  /**
   * 가입에는 프로필이 필수다 (FR-1 · 케이스 7).
   *
   * <p>객체 자체의 부재를 여기서 400으로 끊는 이유는 {@code ConsentSubmissionRequest}가 재동의와 공용이기 때문이다 — 애너테이션으로 필수를
   * 걸면 프로필을 보낼 이유가 없는 재동의까지 막힌다. 안쪽 {@code birthDate} 누락은 Bean Validation이 이미 400으로 잡는다.
   */
  private SignupCommand.Profile profile(ConsentSubmissionRequest request, String acceptLanguage) {
    ProfileSubmission submission = request.profile();
    if (submission == null) {
      throw new InvalidRequestException("가입에는 프로필(생년월일)이 필요합니다.");
    }
    return new SignupCommand.Profile(
        submission.birthDate(),
        AcceptLanguages.countryOf(acceptLanguage),
        AcceptLanguages.languageOf(acceptLanguage));
  }
}
