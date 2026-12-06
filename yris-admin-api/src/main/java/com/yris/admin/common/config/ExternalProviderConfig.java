package com.yris.admin.common.config;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 외부 작품 식별자 공급자(AniList·TMDB) 호출 배선.
 *
 * <p>전용 어댑터 패키지를 두지 않는다 — service가 외부 연동을 직접 하고 클라이언트 빈만 여기 둔다({@code backend-module.md} §3).
 *
 * <p><strong>타임아웃이 하나뿐인 이유</strong>: 두 공급자를 병렬로 부르므로 이 값이 곧 엔드포인트 상한이다. 공급자별로 다르게 두면 상한이 둘이 되고, 느린
 * 쪽이 ARCH §2의 «후보 조회 p95 3초»를 조용히 넘긴다. <strong>재시도도 두지 않는다</strong> — 어드민이 버튼으로 다시 부르는 명시적 실행이라 서버가
 * 대신 기다릴 이유가 없다.
 */
@Configuration(proxyBeanMethods = false)
public class ExternalProviderConfig {

  /** ARCH §2의 후보 조회 p95 3초 안에 들도록 잡은 값. 연결·읽기에 같은 값을 준다. */
  private static final Duration PROVIDER_TIMEOUT = Duration.ofMillis(2_500);

  @Bean
  RestClient anilistRestClient(@Value("${yris.provider.anilist.url}") String url) {
    return RestClient.builder().baseUrl(url).requestFactory(timeoutedRequestFactory()).build();
  }

  /**
   * TMDB는 v4 Read Access Token을 {@code Authorization: Bearer}로 받는다.
   *
   * <p>키는 서버 보관이다({@code constraints.md} C-6) — 브라우저가 직접 부르면 키가 노출되고 약관 이행 주체가 흐려진다.
   *
   * <p>토큰이 비어 있어도 <strong>기동은 성공한다</strong>. 그 상태에서 TMDB 블록만 {@code failed}로 나가고 AniList 후보와 수기 입력
   * 경로는 그대로 산다 — 토큰 없는 로컬에서 나머지 작업이 막히지 않게 한 선택이다.
   */
  @Bean
  RestClient tmdbRestClient(
      @Value("${yris.provider.tmdb.url}") String url,
      @Value("${yris.provider.tmdb.token:}") String token) {
    return RestClient.builder()
        .baseUrl(url)
        .defaultHeader("Authorization", "Bearer " + token)
        .requestFactory(timeoutedRequestFactory())
        .build();
  }

  /**
   * 두 공급자를 동시에 태우는 실행기.
   *
   * <p>가상 스레드다 — 이 작업은 계산이 아니라 <strong>기다림</strong>이고, 공용 ForkJoin 풀에 블로킹 호출을 얹으면 그 풀을 쓰는 다른 작업까지
   * 함께 막힌다. 요청당 스레드 두 개를 새로 만드는 비용은 가상 스레드에서 무시할 수준이라 풀 크기를 정할 필요도 없다.
   */
  @Bean(destroyMethod = "close")
  ExecutorService externalProviderExecutor() {
    return Executors.newVirtualThreadPerTaskExecutor();
  }

  private static ClientHttpRequestFactory timeoutedRequestFactory() {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(PROVIDER_TIMEOUT);
    factory.setReadTimeout(PROVIDER_TIMEOUT);
    return factory;
  }
}
