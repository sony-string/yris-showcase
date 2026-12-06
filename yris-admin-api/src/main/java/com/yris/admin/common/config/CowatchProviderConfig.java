package com.yris.admin.common.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 같이보기 회차 수집(FDH-230)이 부르는 Wikidata 클라이언트 배선과 넷플릭스 쿼리 설정(SPEC §6.2).
 *
 * <p>넷플릭스는 서버가 부르지 않는다 — 관리자 크롬의 어드민 확장이 읽는다(SD-28). 여기 남은 넷플릭스 값은 화면에 내주는 {@code Videos} 쿼리
 * ID·버전뿐이다({@link NetflixProviderProperties}).
 *
 * <p>{@link ExternalProviderConfig}의 2.5초와 섞지 않는다 — 그쪽은 작품 등록 후보 조회의 p95 상한이고, 여기는 Wikidata 5초다. 응답
 * 전체의 상한과 요청 마감 45초는 흐름({@code ProviderCallRunner})이 진다. 여기 값은 연결·읽기 한 번의 상한이다. 리다이렉트를 따라가지 않고 쿠키
 * 저장소도 두지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({NetflixProviderProperties.class, TvingProviderProperties.class})
public class CowatchProviderConfig {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

  /** Wikidata SPARQL. 연락처가 든 {@code User-Agent}를 요구한다. */
  @Bean
  RestClient wikidataRestClient(
      @Value("${yris.provider.wikidata.url}") String url,
      @Value("${yris.provider.wikidata.user-agent}") String userAgent,
      @Value("${yris.provider.wikidata.timeout:5s}") Duration timeout) {
    return RestClient.builder()
        .baseUrl(url)
        .defaultHeader("User-Agent", userAgent)
        .requestFactory(requestFactory(timeout))
        .build();
  }

  private static JdkClientHttpRequestFactory requestFactory(Duration readTimeout) {
    HttpClient httpClient =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
    factory.setReadTimeout(readTimeout);
    return factory;
  }
}
