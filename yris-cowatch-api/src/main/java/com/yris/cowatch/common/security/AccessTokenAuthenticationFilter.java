package com.yris.cowatch.common.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * {@code Authorization: Bearer} 토큰을 검증해 통과한 사용자 UUID와 시스템 계정 표시, 비회원이면 그 이름을 요청 속성에 심는다.
 *
 * <p><b>여기서 401을 던지지 않는다</b>: 토큰이 없거나 무효면 속성을 심지 않고 통과시키고, 인증이 필요한 엔드포인트에서 {@link
 * AuthenticatedUserArgumentResolver}가 401을 낸다. 그래야 오류 응답이 전부 오류 advice 한 곳을 지나 형식이 갈리지 않고, 인증이 필요
 * 없는 경로(헬스·대체 구현의 토큰 발급)가 무효 토큰이 딸려 왔다는 이유로 막히지 않는다. core와 같은 구조다.
 *
 * <p>Spring Security를 쓰지 않는다 — 필요한 것은 토큰 하나를 검증해 사용자를 꺼내는 것뿐이고 인가 규칙·세션이 없다.
 */
public class AccessTokenAuthenticationFilter extends OncePerRequestFilter {

  /** 검증을 통과한 사용자 UUID가 담기는 요청 속성 키. 도메인 코드는 이 키를 모르고 {@code @AuthenticatedUser}로만 받는다. */
  public static final String AUTHENTICATED_USER_ID =
      AccessTokenAuthenticationFilter.class.getName();

  /**
   * 검증을 통과한 토큰이 시스템 계정인지({@link Boolean})가 담기는 요청 속성 키 — 사용자 UUID와 함께 심는다. 도메인 코드는 이 키를 모르고 이용 사건
   * 기록 문맥({@code UsageContext})으로만 받는다.
   */
  public static final String AUTHENTICATED_SYSTEM_ACCOUNT =
      AccessTokenAuthenticationFilter.class.getName() + ".systemAccount";

  /**
   * 비회원 토큰이 실어 온 이름({@link com.yris.cowatch.common.profile.DisplayName})이 담기는 요청 속성 키 — 비회원일 때만
   * 심는다. 이 속성이 있으면 비회원 요청이다. 도메인 코드는 이 키를 모르고 회원 전용 관문({@code @AuthenticatedUser(guestAllowed =
   * false)})·비회원 인자({@link GuestRequester})·이용 사건 기록 문맥으로만 받는다.
   */
  public static final String AUTHENTICATED_GUEST =
      AccessTokenAuthenticationFilter.class.getName() + ".guest";

  private static final String BEARER_PREFIX = "Bearer ";

  private final AccessTokenVerifier verifier;

  public AccessTokenAuthenticationFilter(AccessTokenVerifier verifier) {
    this.verifier = verifier;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    bearerToken(request)
        .flatMap(verifier::verify)
        .ifPresent(
            verified -> {
              request.setAttribute(AUTHENTICATED_USER_ID, verified.userId());
              request.setAttribute(AUTHENTICATED_SYSTEM_ACCOUNT, verified.systemAccount());
              if (verified.guest()) {
                request.setAttribute(AUTHENTICATED_GUEST, verified.guestName());
              }
            });
    filterChain.doFilter(request, response);
  }

  private static Optional<String> bearerToken(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null || !header.startsWith(BEARER_PREFIX)) {
      return Optional.empty();
    }
    return Optional.of(header.substring(BEARER_PREFIX.length()).trim());
  }
}
