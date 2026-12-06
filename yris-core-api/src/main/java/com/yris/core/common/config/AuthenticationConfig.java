package com.yris.core.common.config;

import com.yris.core.common.security.AccessTokenAuthenticationFilter;
import com.yris.core.common.security.ActiveUserGuard;
import com.yris.core.common.token.AccessTokenProvider;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * AT 인증 필터 배선.
 *
 * <p>필터를 {@code @Component}가 아니라 여기 {@code @Bean}으로 두는 것은 의도다: {@code @WebMvcTest} 슬라이스는 {@code
 * Filter} 빈을 자동으로 끌어오는데, 그러면 필터의 협력자(토큰 검증기·활성 검사)까지 슬라이스마다 채워 넣어야 해서 인증과 무관한 컨트롤러 테스트가 인증 배선에 묶인다.
 * 평범한 {@code @Configuration}은 슬라이스에서 제외되므로 필터는 전체 컨텍스트에서만 뜬다.
 */
@Configuration
public class AuthenticationConfig {

  @Bean
  public AccessTokenAuthenticationFilter accessTokenAuthenticationFilter(
      AccessTokenProvider accessTokenProvider, ActiveUserGuard activeUserGuard) {
    return new AccessTokenAuthenticationFilter(accessTokenProvider, activeUserGuard);
  }

  /**
   * 등록을 명시하는 것은 <b>순서</b> 때문이다 — 뒤에 서는 레이트리밋 필터가 이 필터가 심은 계정 식별자를 읽는다.
   *
   * <p>등록 빈을 두면 Boot 의 필터 자동 등록은 일어나지 않는다(같은 인스턴스를 두 번 붙이지 않는다).
   */
  @Bean
  public FilterRegistrationBean<AccessTokenAuthenticationFilter>
      accessTokenAuthenticationFilterRegistration(AccessTokenAuthenticationFilter filter) {
    FilterRegistrationBean<AccessTokenAuthenticationFilter> registration =
        new FilterRegistrationBean<>(filter);
    registration.addUrlPatterns("/*");
    registration.setOrder(AccessTokenAuthenticationFilter.FILTER_ORDER);
    return registration;
  }
}
