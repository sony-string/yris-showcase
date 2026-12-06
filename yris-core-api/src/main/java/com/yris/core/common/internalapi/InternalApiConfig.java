package com.yris.core.common.internalapi;

import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.handler.MappedInterceptor;

/**
 * 서비스 간 API 전용 내부 포트 — 공개 포트 옆에 커넥터를 하나 더 열고 {@link InternalPortGuard}로 두 포트의 역할을 가른다.
 *
 * <p>공개 로드밸런서는 공개 포트만 대상으로 삼고, 내부 포트는 같이보기 서버의 보안그룹에만 열린다. 공개 로드밸런서에 경로 차단 규칙을 두지 않는 것은 경로 표기 변형으로
 * 우회되기 때문이다 — 막는 것은 이 가드 하나다.
 *
 * <p>포트를 {@code @ConfigurationProperties} 빈이 아니라 {@code @Value} 기본값으로 받는다. 속성 빈을 요구하면
 * {@code @WebMvcTest} 슬라이스가 그 배선에 묶이는데, 슬라이스는 {@code @ConfigurationPropertiesScan}을 돌지 않아 기존 컨트롤러
 * 슬라이스 테스트가 부팅에 실패한다({@code WebMvcConfig}와 같은 이유).
 */
@Configuration
public class InternalApiConfig {

  private final int internalPort;

  public InternalApiConfig(@Value("${yris.internal-api.port:8081}") int internalPort) {
    this.internalPort = internalPort;
  }

  /** 웹 서버가 없는 테스트 컨텍스트에서는 불리지 않아 무해하다. */
  @Bean
  public WebServerFactoryCustomizer<TomcatServletWebServerFactory> internalApiConnector() {
    return factory -> {
      Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
      connector.setPort(internalPort);
      factory.addAdditionalConnectors(connector);
    };
  }

  /**
   * 가드를 {@code WebMvcConfigurer#addInterceptors}가 아니라 {@link MappedInterceptor} 빈으로 건다.
   *
   * <p>{@code addInterceptors}로 건 인터셉터는 액추에이터 핸들러 매핑에 붙지 않는다 — 그러면 내부 포트의 {@code /actuator/health}가
   * 가드를 비켜 간다. 빈으로 등록하면 모든 핸들러 매핑이 찾아 붙인다.
   */
  @Bean
  public MappedInterceptor internalPortGuard() {
    return new MappedInterceptor(new String[] {"/**"}, new InternalPortGuard(internalPort));
  }
}
