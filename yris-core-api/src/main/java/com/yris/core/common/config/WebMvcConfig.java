package com.yris.core.common.config;

import com.yris.core.common.observability.UsageEvents;
import com.yris.core.common.security.AuthenticatedUserArgumentResolver;
import com.yris.core.common.web.YrisHeaders;
import com.yris.core.common.web.language.RequestLanguageArgumentResolver;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 웹 계층 확장 배선.
 *
 * <p>ArgumentResolver는 협력자가 없다(요청 속성만 읽는다) — {@code @WebMvcTest} 슬라이스가 이 설정을 함께 로딩해도 인증 배선을 요구하지 않는
 * 이유다. 실제 인증은 {@link AuthenticationConfig}의 필터가 하고, 슬라이스에는 그 필터가 없으므로 인증이 필요한 엔드포인트는 401로 끝난다.
 *
 * <p>CORS 허용 목록을 {@code @ConfigurationProperties} 빈이 아니라 {@code @Value} 기본값으로 받는 것도 같은 이유다 — 이 설정이
 * 빈 하나라도 요구하는 순간 모든 슬라이스가 그 배선에 묶인다({@code @ConfigurationPropertiesScan}은 슬라이스 테스트에서 돌지 않는다).
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

  /** 필터 체인의 맨 앞. 뒤에 서는 필터가 응답을 일찍 써도 CORS 헤더는 이미 붙어 있어야 한다. */
  public static final int CORS_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE;

  private final String[] allowedOrigins;

  /**
   * 이용 사건 기록기의 켜기 설정과 웹 출처 목록도 여기서 정한다 — 웹/확장 구분이 이 허용 목록을 기준으로 하고, 기록기가 정적이라 슬라이스 테스트가 새 빈 배선에 묶이지
   * 않는다.
   *
   * @param usageEventsEnabled 이용 사건 기록 켜기(기본 꺼짐). 꺼져 있어도 헤더 허용·응답은 같다
   */
  public WebMvcConfig(
      @Value("${yris.cors.allowed-origins:http://localhost:5173}") String[] allowedOrigins,
      @Value("${yris.usage-events.enabled:false}") boolean usageEventsEnabled) {
    this.allowedOrigins = allowedOrigins;
    UsageEvents.configure(usageEventsEnabled, allowedOrigins);
  }

  /**
   * CORS 를 <b>MVC 매핑이 아니라 필터</b>로 건다.
   *
   * <p>매핑은 디스패처에 도달한 요청에만 적용된다. 그런데 이 서버에는 디스패처 앞에서 응답을 직접 쓰는 필터가 있다 — 레이트리밋의 429 다. 매핑만 두면 그 429 에
   * CORS 헤더가 붙지 않고, 브라우저는 본문도 상태도 화면에 넘겨주지 않는다. FE 는 그것을 「연결 실패」로만 보게 되어 「요청이 너무 많다」는 안내가 영원히 뜨지
   * 않는다.
   *
   * <p>필터를 맨 앞에 세우는 것이 그래서 계약이다 — 뒤에 서는 어떤 필터가 응답을 일찍 써도 헤더는 이미 붙어 있다.
   *
   * <p>허용 헤더에 방문자 번호 헤더가 있어야 하는 이유: 비회원 가이드 요청은 그 헤더를 실은 교차 출처 요청이라 브라우저가 사전 요청을 먼저 보낸다. 목록에 없으면 사전
   * 요청이 거부되고 본 요청은 아예 나가지 않는다 — 서버 로그에는 아무것도 남지 않는다.
   *
   * <p>진입 경로·모달을 연 곳·기록 거부·화면 표시 언어 헤더도 같은 이유로 허용 목록에 둔다 — 웹이 그 헤더를 싣기 시작하는 순간 사전 요청이 생긴다. {@code
   * Sec-GPC}는 브라우저가 붙이는 헤더라 목록이 필요 없다.
   *
   * <p>노출 헤더에 방문자 번호 헤더가 있어야 하는 이유: 교차 출처 응답의 헤더는 노출 목록에 있는 것만 스크립트가 읽는다. 없으면 FE 가 쿠키가 지워졌을 때 되살릴
   * 번호를 저장하지 못한다(ARCH-FDH-12 §5.6).
   *
   * <p>허용 목록은 정확 일치다: FE 공용 fetch 래퍼가 전 요청 credentials:'include' 이고, 그 모드에서는 와일드카드 오리진이 금지된다.
   */
  @Bean
  public FilterRegistrationBean<CorsFilter> corsFilterRegistration() {
    CorsConfiguration configuration = new CorsConfiguration();
    configuration.setAllowedOrigins(Arrays.asList(allowedOrigins));
    configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
    configuration.setAllowedHeaders(
        List.of(
            HttpHeaders.AUTHORIZATION,
            HttpHeaders.CONTENT_TYPE,
            YrisHeaders.VISITOR_ID,
            YrisHeaders.ENTRY,
            YrisHeaders.OPEN_FROM,
            YrisHeaders.NO_TRACK,
            YrisHeaders.DISPLAY_LANGUAGE));
    configuration.setExposedHeaders(List.of(YrisHeaders.VISITOR_ID));
    configuration.setAllowCredentials(true);
    configuration.setMaxAge(3600L);

    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/**", configuration);

    FilterRegistrationBean<CorsFilter> registration =
        new FilterRegistrationBean<>(new CorsFilter(source));
    registration.addUrlPatterns("/*");
    registration.setOrder(CORS_FILTER_ORDER);
    return registration;
  }

  @Override
  public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
    resolvers.add(new AuthenticatedUserArgumentResolver());
    resolvers.add(new RequestLanguageArgumentResolver());
  }
}
