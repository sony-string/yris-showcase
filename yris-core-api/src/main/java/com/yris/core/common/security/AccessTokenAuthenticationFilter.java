package com.yris.core.common.security;

import com.yris.core.common.token.AccessTokenProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * AT 인증 — 서명·만료 검증 + 활성 검사를 거친 사용자 식별자를 요청 속성에 심는다.
 *
 * <p>토큰의 {@code sub}는 {@code uid}지만 속성에 심는 것은 <b>내부 id</b>다(§6 D-10) — 환산은 {@link ActiveUserGuard}가
 * 활성 검사와 한 조회로 처리하므로, 이 경계 안쪽({@code @AuthenticatedUser} 이후)은 uid의 존재를 모른다.
 *
 * <p>Spring Security를 도입하지 않았다. 1차에 필요한 것이 "Bearer AT 하나를 검증해 사용자 식별자를 꺼내는 것"뿐이고(인가 규칙·필터 체인·세션 관리가
 * 없다), 유저 인증의 성격이 권한 통제가 아니라 진행도 기억용 개인화라(D-18) 프레임워크가 주는 것보다 감춰 두는 것이 많아지기 때문이다.
 *
 * <p><b>여기서 401을 던지지 않는다</b>: 토큰이 없거나 무효이면 속성을 심지 않고 그냥 통과시키고, 인증이 필요한 엔드포인트에서 {@link
 * AuthenticatedUserArgumentResolver}가 401을 낸다. 그래야 ① 오류 응답이 전부 {@code @RestControllerAdvice} 한 곳을
 * 지나 ProblemDetail 형식이 갈리지 않고, ② 비인증 엔드포인트(정책 문서 조회 — US-7)가 무효 토큰이 딸려 왔다는 이유로 막히지 않는다.
 */
public class AccessTokenAuthenticationFilter extends OncePerRequestFilter {

  /**
   * 검증을 통과한 사용자 식별자가 담기는 요청 속성 키.
   *
   * <p>공개인 것은 이 필터 뒤에 서는 다른 공통 필터(레이트리밋의 계정 키)가 같은 속성을 읽기 때문이다. 도메인 코드는 이 키를 모른다 — 컨트롤러는
   * {@code @AuthenticatedUser} 파라미터로만 인증 주체를 받는다.
   */
  public static final String AUTHENTICATED_USER_ID =
      AccessTokenAuthenticationFilter.class.getName();

  /** 필터 순서 — 뒤에 서는 필터(레이트리밋)가 이 값을 기준으로 자리를 잡는다. */
  public static final int FILTER_ORDER = 100;

  private static final String BEARER_PREFIX = "Bearer ";

  private final AccessTokenProvider accessTokenProvider;
  private final ActiveUserGuard activeUserGuard;

  public AccessTokenAuthenticationFilter(
      AccessTokenProvider accessTokenProvider, ActiveUserGuard activeUserGuard) {
    this.accessTokenProvider = accessTokenProvider;
    this.activeUserGuard = activeUserGuard;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    bearerToken(request)
        .flatMap(accessTokenProvider::verify)
        .flatMap(activeUserGuard::resolveActiveId)
        .ifPresent(userId -> request.setAttribute(AUTHENTICATED_USER_ID, userId));
    filterChain.doFilter(request, response);
  }

  private Optional<String> bearerToken(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null || !header.startsWith(BEARER_PREFIX)) {
      return Optional.empty();
    }
    return Optional.of(header.substring(BEARER_PREFIX.length()).trim());
  }
}
