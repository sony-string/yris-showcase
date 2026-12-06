package com.yris.core.common.config;

import io.netty.channel.ChannelOption;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

/**
 * 외부 연동 HTTP 클라이언트 빈 (backend-module §3 — "클라이언트 빈 설정은 common/config").
 *
 * <p>타임아웃을 명시하는 것이 이 설정의 요점이다: 기본값은 무한 대기라 provider가 응답하지 않으면 OAuth 콜백 요청이 서블릿 스레드를 물고 늘어진다. 짧게 끊어
 * 실패로 만들면 {@code /?auth=error} 착지라는 정해진 경로로 흡수된다(SPEC §8 "Google 응답 지연·실패").
 */
@Configuration
public class WebClientConfig {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
  private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(5);

  @Bean
  public WebClient webClient() {
    HttpClient httpClient =
        HttpClient.create()
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) CONNECT_TIMEOUT.toMillis())
            .responseTimeout(RESPONSE_TIMEOUT);
    return WebClient.builder().clientConnector(new ReactorClientHttpConnector(httpClient)).build();
  }
}
