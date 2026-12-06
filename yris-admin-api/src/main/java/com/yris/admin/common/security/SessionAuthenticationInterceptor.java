package com.yris.admin.common.security;

import com.yris.admin.common.exception.UnauthenticatedException;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 화이트리스트 밖 요청을 유효한 세션 없이 통과시키지 않는다.
 *
 * <p>만료 판정을 컨테이너의 유휴 만료에 맡기지 않고 <strong>발급 시각 + 수명</strong>을 매 요청 직접 검사한다. 유휴 만료는 요청이 올 때마다 뒤로 밀려,
 * 화면을 열어 두거나 새로고침하는 것만으로 로그인 하루가 다시 시작된다.
 *
 * <p>거절 응답을 여기서 조립하지 않는다. 예외만 던지면 프레임워크가 그것을 어드바이스로 넘겨 주므로, 오류 본문이 만들어지는 곳이 한 군데로 남는다.
 *
 * <p>협력자를 {@link Clock} 하나로 좁힌 것은 의도다. 이 인터셉터는 {@code WebMvcConfigurer}를 거쳐 등록되고 그 타입은 컨트롤러 슬라이스
 * 테스트에 자동으로 딸려 오므로, 협력자가 늘수록 인증과 무관한 후속 컨트롤러 테스트가 이 배선에 묶인다.
 */
public class SessionAuthenticationInterceptor implements HandlerInterceptor {

  private final Clock clock;
  private final Duration sessionTtl;

  public SessionAuthenticationInterceptor(Clock clock, Duration sessionTtl) {
    this.clock = clock;
    this.sessionTtl = sessionTtl;
  }

  @Override
  public boolean preHandle(
      HttpServletRequest request, HttpServletResponse response, Object handler) {
    // 프리플라이트는 경로가 아니라 요청의 성질이라 경로 화이트리스트로는 잡히지 않는다.
    // 프레임워크가 프리플라이트에도 인터셉터를 물려 주므로, 이 검사가 없으면 브라우저가 본 요청을
    // 보내기 전에 401을 받아 로그인 자체가 불가해진다.
    if (CorsUtils.isPreFlightRequest(request)) {
      return true;
    }

    // 오류 디스패치는 이미 결론이 난 응답을 컨테이너가 오류 페이지로 되돌려 보내는 단계다. 여기서 다시
    // 검사하면 서버 오류가 통째로 401로 덮여, 로그인 중 DB가 끊긴 것과 비밀번호가 틀린 것이 같은
    // 응답으로 보인다. 오류 경로를 여는 것이 아니다 — 주소를 직접 친 요청은 평범한 요청이라 그대로 잡힌다.
    if (request.getDispatcherType() != DispatcherType.REQUEST) {
      return true;
    }

    Optional<AdminSessionState> session = AdminSession.read(request);
    if (session.isEmpty() || hasExpired(session.get())) {
      // 만료된 세션을 남겨 두면 같은 식별자로 다시 들어올 여지가 생긴다. 세션이 없으면 no-op다.
      AdminSession.discard(request);
      throw new UnauthenticatedException();
    }

    AdminSession.markAuthenticated(request, session.get().accountId());
    return true;
  }

  /** 만료 시각 그 자체는 이미 만료다 — 응답으로 내려준 시각과 거부가 시작되는 시점이 같아야 한다. */
  private boolean hasExpired(AdminSessionState session) {
    return !clock.instant().isBefore(session.expiresAt(sessionTtl));
  }
}
