package com.yris.core.common.config;

import com.yris.core.common.security.CookieProperties;
import com.yris.core.common.web.VisitorIdFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 방문자 번호 필터 배선 (ARCH-FDH-12 LD-26).
 *
 * <p>{@link AuthenticationConfig}와 같은 이유로 {@code @Component}가 아니라 여기 {@code @Bean}이다 — 슬라이스 테스트가 이
 * 필터와 쿠키 설정 배선에 묶이지 않는다.
 */
@Configuration
public class VisitorIdConfig {

  /** 경로는 {@code /v1}만 — {@code /auth} 등 다른 경로에는 번호도 쿠키도 싣지 않는다. */
  @Bean
  public FilterRegistrationBean<VisitorIdFilter> visitorIdFilterRegistration(
      CookieProperties cookieProperties) {
    FilterRegistrationBean<VisitorIdFilter> registration =
        new FilterRegistrationBean<>(new VisitorIdFilter(cookieProperties.secure()));
    registration.addUrlPatterns("/v1/*");
    registration.setOrder(VisitorIdFilter.FILTER_ORDER);
    return registration;
  }
}
