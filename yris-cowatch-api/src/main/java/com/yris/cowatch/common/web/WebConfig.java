package com.yris.cowatch.common.web;

import com.yris.cowatch.common.realtime.ConnectionLimitFilter;
import com.yris.cowatch.common.security.AccessTokenAuthenticationFilter;
import com.yris.cowatch.common.security.AccessTokenVerifier;
import com.yris.cowatch.common.security.AuthenticatedUserArgumentResolver;
import com.yris.cowatch.common.security.GuestRequesterArgumentResolver;
import com.yris.cowatch.common.usage.NoTrack;
import com.yris.cowatch.common.usage.UsageClients;
import com.yris.cowatch.common.usage.UsageContextArgumentResolver;
import com.yris.cowatch.common.usage.VisitorIds;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 웹 계층 배선 — CORS·토큰 인증 필터·{@code @AuthenticatedUser}·비회원 인자·이용 사건 기록 문맥 해석기.
 *
 * <p>CORS를 MVC 매핑이 아니라 필터 체인 맨 앞에 건다. 매핑은 디스패처에 닿은 요청에만 붙으므로, 뒤에 서는 필터가 응답을 일찍 쓰면 그 응답에 CORS 헤더가
 * 빠지고 브라우저는 본문도 상태도 화면에 넘겨주지 않는다.
 *
 * <p>자격 증명(쿠키)을 허용하지 않는다 — 웹은 이 서버로 쿠키를 보내지 않고 액세스 토큰을 헤더로 싣는다. 허용 목록은 설정 {@code
 * yris.cors.allowed-origins}이고, {@code stub} 프로파일은 이 값을 {@code *}로 두어 확장 ID가 정해지기 전에도 확장 개발자가 부를 수
 * 있게 한다.
 */
@Configuration(proxyBeanMethods = false)
public class WebConfig implements WebMvcConfigurer {

  /** 필터 체인의 맨 앞. */
  public static final int CORS_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE;

  /** CORS 바로 뒤 — 인증 필터가 응답을 쓰는 일은 없지만, 쓰더라도 CORS 헤더는 이미 붙어 있어야 한다. */
  public static final int AUTHENTICATION_FILTER_ORDER = CORS_FILTER_ORDER + 100;

  /**
   * 채팅 클린챗 설정·차단·티어표 좋아요 API가 {@code PUT}, 차단 해제·좋아요 취소 API가 {@code DELETE}, 티어표 제목 수정이 {@code
   * PATCH}다. 사전 요청({@code OPTIONS})은 필터가 따로 받는다.
   *
   * @see #corsFilterRegistration
   */
  private static final List<String> ALLOWED_METHODS =
      List.of("GET", "POST", "PUT", "PATCH", "DELETE");

  /**
   * {@code traceparent}는 웹이 추적 문맥을 이어 싣는 헤더다. 방문자 번호·기록 거부 표시는 이용 사건 기록에만 쓴다. {@code Sec-GPC}는
   * 브라우저가 붙이는 헤더라 허용 목록에 두지 않는다.
   */
  private static final List<String> ALLOWED_HEADERS =
      List.of(
          HttpHeaders.AUTHORIZATION,
          HttpHeaders.CONTENT_TYPE,
          "traceparent",
          VisitorIds.HEADER,
          NoTrack.HEADER);

  private final String[] allowedOrigins;

  public WebConfig(@Value("${yris.cors.allowed-origins}") String[] allowedOrigins) {
    this.allowedOrigins = allowedOrigins;
  }

  /** 교차 출처 허용 — 허용 목록 밖의 출처는 사전 요청부터 403이다. */
  @Bean
  public FilterRegistrationBean<CorsFilter> corsFilterRegistration() {
    CorsConfiguration configuration = new CorsConfiguration();
    configuration.setAllowedOriginPatterns(Arrays.asList(allowedOrigins));
    configuration.setAllowedMethods(ALLOWED_METHODS);
    configuration.setAllowedHeaders(ALLOWED_HEADERS);
    configuration.setAllowCredentials(false);
    configuration.setMaxAge(3600L);

    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);

    FilterRegistrationBean<CorsFilter> registration =
        new FilterRegistrationBean<>(new CorsFilter(withoutRealtime(source)));
    registration.addUrlPatterns("/*");
    registration.setOrder(CORS_FILTER_ORDER);
    return registration;
  }

  /**
   * 실시간 연결 핸드셰이크({@code /ws}·{@code /v1/tier-ws})는 CORS 판정에서 뺀다 — Origin 판정은 실시간 설정의 핸드셰이크 허용 목록
   * 하나가 한다. 빼지 않으면 이 필터가 허용 목록에 없는 확장 Origin의 핸드셰이크를 핸드셰이크에 닿기 전에 403으로 끊는다.
   */
  static CorsConfigurationSource withoutRealtime(CorsConfigurationSource source) {
    return request ->
        ConnectionLimitFilter.PATHS.contains(request.getRequestURI())
            ? null
            : source.getCorsConfiguration(request);
  }

  /**
   * 액세스 토큰 검증기 — HTTP 인증 필터와 실시간 연결의 접속 인증이 함께 쓴다.
   *
   * <p>시크릿을 설정 바인딩 빈이 아니라 {@code @Value}로 받는 것도 슬라이스 때문이다 — 슬라이스는 설정 바인딩 빈을 올리지 않는다.
   *
   * @param accessSigningSecret core의 액세스 토큰 서명 시크릿과 같은 값
   * @param clock 시각의 원천. 슬라이스 테스트처럼 시계 빈이 없으면 시스템 시계
   */
  @Bean
  public AccessTokenVerifier accessTokenVerifier(
      @Value("${yris.auth.token.access-signing-secret}") String accessSigningSecret,
      ObjectProvider<Clock> clock) {
    return new AccessTokenVerifier(accessSigningSecret, clock.getIfAvailable(Clock::systemUTC));
  }

  /**
   * 토큰 인증 필터.
   *
   * @param verifier 액세스 토큰 검증기
   */
  @Bean
  public FilterRegistrationBean<AccessTokenAuthenticationFilter> accessTokenFilterRegistration(
      AccessTokenVerifier verifier) {
    FilterRegistrationBean<AccessTokenAuthenticationFilter> registration =
        new FilterRegistrationBean<>(new AccessTokenAuthenticationFilter(verifier));
    registration.addUrlPatterns("/*");
    registration.setOrder(AUTHENTICATION_FILTER_ORDER);
    return registration;
  }

  @Override
  public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
    resolvers.add(new AuthenticatedUserArgumentResolver());
    resolvers.add(new GuestRequesterArgumentResolver());
    resolvers.add(new UsageContextArgumentResolver(UsageClients.of(allowedOrigins)));
  }
}
