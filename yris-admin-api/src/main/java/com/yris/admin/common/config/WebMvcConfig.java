package com.yris.admin.common.config;

import com.yris.admin.common.security.AdminSessionCookies;
import com.yris.admin.common.security.AuthenticatedAdminArgumentResolver;
import com.yris.admin.common.security.SessionAuthenticationInterceptor;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 웹 계층 확장 배선 — 인증 인터셉터·인자 리졸버·CORS.
 *
 * <p>인증은 닫힘이 기본이다. 인터셉터를 {@code /**}에 걸고 {@link #UNAUTHENTICATED_PATHS}만 빼므로, 후속 스토리가 엔드포인트를 더해도 별도
 * 조치 없이 잡힌다.
 *
 * <p>CORS를 필터가 아니라 여기에 두는 것은 거절 지점을 MVC 안에 두기 위해서다. 프레임워크가 등록하는 CORS 인터셉터가 체인 맨 앞에 서므로 401 응답에도
 * CORS 헤더가 실리고, 브라우저가 오류 본문을 읽을 수 있다.
 *
 * <p>세션 삭제 쿠키를 여기서 빈으로 만든다. 컨트롤러 슬라이스 테스트는 {@code WebMvcConfigurer}와 {@code @ControllerAdvice}를
 * 자동으로 끌어오지만 평범한 설정 클래스는 제외하므로, 어드바이스가 쓰는 협력자를 다른 설정에 두면 인증과 무관한 컨트롤러 테스트가 전부 깨진다.
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

  /**
   * 세션 없이 닿을 수 있는 경로 전부.
   *
   * <p>목록이 늘지 않는 것이 이 서비스의 유일한 안전장치다. 늘리면 무인증 표면을 검사하는 테스트가 기대 목록과 어긋나 실패하므로, 표면 증가가 리뷰에 걸린다.
   *
   * <p>메서드 한정은 여기서 못 한다 — 제외 목록이 경로만 받는다. 세 경로 모두 핸들러가 한 메서드에만 매핑돼 있어 나머지 메서드는 인터셉터에 닿기 전에 405로
   * 끝난다.
   */
  public static final List<String> UNAUTHENTICATED_PATHS =
      List.of("/auth/login", "/auth/logout", "/actuator/health");

  private final Clock clock;
  private final Duration sessionTtl;
  private final String[] allowedOrigins;

  public WebMvcConfig(
      Clock clock,
      @Value("${yris.admin.session.ttl:P1D}") Duration sessionTtl,
      @Value("${yris.cors.allowed-origins:http://localhost:5173}") String[] allowedOrigins) {
    this.clock = clock;
    this.sessionTtl = sessionTtl;
    this.allowedOrigins = allowedOrigins.clone();
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    registry
        .addInterceptor(new SessionAuthenticationInterceptor(clock, sessionTtl))
        .addPathPatterns("/**")
        .excludePathPatterns(UNAUTHENTICATED_PATHS);
  }

  @Override
  public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
    resolvers.add(new AuthenticatedAdminArgumentResolver());
  }

  @Override
  public void addCorsMappings(CorsRegistry registry) {
    // 어드민 웹은 전 요청을 credentials 포함으로 보낸다. credentials 모드에서는 와일드카드 오리진이
    // 금지되므로 정확 일치 목록만 쓴다.
    //
    // PUT·PATCH·DELETE는 프리플라이트를 거치는 메서드라 이 목록에 없으면 브라우저가 본요청을 아예 보내지
    // 않는다 — 서버 로그에는 OPTIONS만 남고, 서버 쪽에서는 아무 오류도 보이지 않는다.
    // PATCH는 티어리스트 작품 고치기가 쓴다.
    registry
        .addMapping("/**")
        .allowedOrigins(allowedOrigins)
        .allowedMethods(
            HttpMethod.GET.name(),
            HttpMethod.POST.name(),
            HttpMethod.PUT.name(),
            HttpMethod.PATCH.name(),
            HttpMethod.DELETE.name(),
            HttpMethod.OPTIONS.name())
        .allowedHeaders(HttpHeaders.CONTENT_TYPE)
        .allowCredentials(true)
        .maxAge(3600);
  }

  /**
   * 발급은 컨테이너가 하고 삭제만 앱이 한다 — 두 쪽이 같은 설정 키를 읽어야 브라우저가 같은 쿠키로 인식한다.
   *
   * <p>수명({@code max-age})은 넘기지 않는다. 삭제 쿠키의 수명은 언제나 0이고, 발급 쿠키의 수명은 컨테이너 몫이다.
   */
  @Bean
  public AdminSessionCookies adminSessionCookies(
      @Value("${server.servlet.session.cookie.name}") String name,
      @Value("${server.servlet.session.cookie.path}") String path,
      @Value("${server.servlet.session.cookie.secure}") boolean secure,
      @Value("${server.servlet.session.cookie.same-site}") String sameSite) {
    return new AdminSessionCookies(name, path, secure, sameSite);
  }
}
