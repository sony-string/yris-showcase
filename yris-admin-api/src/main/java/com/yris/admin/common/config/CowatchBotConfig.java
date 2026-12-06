package com.yris.admin.common.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 같이보기 시계 봇 배선 — 설정 묶음 둘과 RestClient 빈 둘(SPEC-FDH-307-admin-be §3.6·§3.10·§3.11 ·
 * SPEC-FDH-336-admin-be §3.5·§3.8).
 *
 * <ul>
 *   <li>{@code coreInternalRestClient} — core 내부 포트의 시스템 계정 첫 RT 발급. 연결 1초·읽기 3초.
 *   <li>{@code botSupervisorRestClient} — 봇 서버 감독 REST. 연결 1초·읽기 3초(ARCH-FDH-307 §5 ②).
 * </ul>
 *
 * <p>둘 다 다시 시도하지 않고 리다이렉트를 따라가지 않는다({@code CowatchProviderConfig} 선례). 첫 RT 는 부를 때마다 새 값이 나오고, 감독
 * 명령은 멱등이 아닌 것이 있어서다. 감독 주소가 비면 클라이언트는 만들되 부르는 쪽이 먼저 확인해 닫는다. core 주소는 비면 기동이 실패한다({@link
 * CoreInternalProperties}).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({CowatchBotProperties.class, CoreInternalProperties.class})
public class CowatchBotConfig {

  static final Duration CORE_CONNECT_TIMEOUT = Duration.ofSeconds(1);
  static final Duration CORE_READ_TIMEOUT = Duration.ofSeconds(3);
  static final Duration SUPERVISOR_CONNECT_TIMEOUT = Duration.ofSeconds(1);
  static final Duration SUPERVISOR_READ_TIMEOUT = Duration.ofSeconds(3);

  @Bean
  RestClient coreInternalRestClient(CoreInternalProperties properties) {
    return restClient(
        requestFactory(CORE_CONNECT_TIMEOUT, CORE_READ_TIMEOUT), properties.internalBaseUrl());
  }

  @Bean
  RestClient botSupervisorRestClient(CowatchBotProperties properties) {
    return restClient(
        requestFactory(SUPERVISOR_CONNECT_TIMEOUT, SUPERVISOR_READ_TIMEOUT),
        properties.supervisor().url());
  }

  /** 리다이렉트를 따라가지 않는 JDK 클라이언트 — 패키지 공개는 시간 설정을 확인하는 단위 테스트용이다(FDH-320 케이스 116 · FDH-341 케이스 57). */
  static JdkClientHttpRequestFactory requestFactory(Duration connectTimeout, Duration readTimeout) {
    HttpClient httpClient =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(connectTimeout)
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
    factory.setReadTimeout(readTimeout);
    return factory;
  }

  private static RestClient restClient(JdkClientHttpRequestFactory factory, String baseUrl) {
    RestClient.Builder builder = RestClient.builder().requestFactory(factory);
    if (!baseUrl.isBlank()) {
      builder.baseUrl(baseUrl.strip());
    }
    return builder.build();
  }
}
