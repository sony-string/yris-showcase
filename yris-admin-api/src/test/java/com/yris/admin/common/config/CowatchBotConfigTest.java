package com.yris.admin.common.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

/** 시계 봇 배선(SPEC-FDH-307-admin-be §3.6·§3.10 · SPEC-FDH-336-admin-be §3.5). */
class CowatchBotConfigTest {

  @Test
  @DisplayName("케이스 116 — 감독 클라이언트는 연결 1초·읽기 3초, 리다이렉트를 따라가지 않는다")
  void supervisorTimeouts() {
    assertThat(CowatchBotConfig.SUPERVISOR_CONNECT_TIMEOUT).isEqualTo(Duration.ofSeconds(1));
    assertThat(CowatchBotConfig.SUPERVISOR_READ_TIMEOUT).isEqualTo(Duration.ofSeconds(3));

    JdkClientHttpRequestFactory factory =
        CowatchBotConfig.requestFactory(
            CowatchBotConfig.SUPERVISOR_CONNECT_TIMEOUT, CowatchBotConfig.SUPERVISOR_READ_TIMEOUT);
    HttpClient httpClient = (HttpClient) ReflectionTestUtils.getField(factory, "httpClient");

    assertThat(httpClient.connectTimeout()).contains(Duration.ofSeconds(1));
    assertThat(httpClient.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
    assertThat(ReflectionTestUtils.getField(factory, "readTimeout"))
        .isEqualTo(Duration.ofSeconds(3));
  }

  @Test
  @DisplayName("FDH-341 케이스 57 — core 첫 RT 클라이언트는 연결 1초·읽기 3초, 리다이렉트를 따라가지 않는다")
  void coreInternalTimeouts() {
    assertThat(CowatchBotConfig.CORE_CONNECT_TIMEOUT).isEqualTo(Duration.ofSeconds(1));
    assertThat(CowatchBotConfig.CORE_READ_TIMEOUT).isEqualTo(Duration.ofSeconds(3));

    JdkClientHttpRequestFactory factory =
        CowatchBotConfig.requestFactory(
            CowatchBotConfig.CORE_CONNECT_TIMEOUT, CowatchBotConfig.CORE_READ_TIMEOUT);
    HttpClient httpClient = (HttpClient) ReflectionTestUtils.getField(factory, "httpClient");

    assertThat(httpClient.connectTimeout()).contains(Duration.ofSeconds(1));
    assertThat(httpClient.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
    assertThat(ReflectionTestUtils.getField(factory, "readTimeout"))
        .isEqualTo(Duration.ofSeconds(3));

    RestClient bean =
        new CowatchBotConfig()
            .coreInternalRestClient(new CoreInternalProperties("http://localhost:8081"));
    JdkClientHttpRequestFactory wired =
        (JdkClientHttpRequestFactory) ReflectionTestUtils.getField(bean, "clientRequestFactory");
    HttpClient wiredClient = (HttpClient) ReflectionTestUtils.getField(wired, "httpClient");
    assertThat(wiredClient.connectTimeout()).contains(Duration.ofSeconds(1));
    assertThat(wiredClient.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
    assertThat(ReflectionTestUtils.getField(wired, "readTimeout")).isEqualTo(Duration.ofSeconds(3));
  }

  @Test
  @DisplayName("케이스 127(설정 부분) — CowatchBotProperties 의 toString 에 토큰이 없다")
  void propertiesHideToken() {
    CowatchBotProperties properties =
        new CowatchBotProperties(
            new CowatchBotProperties.Supervisor(
                "http://localhost:18090",
                "example-bot-supervisor-token-for-tests"));

    assertThat(properties.toString())
        .doesNotContain("example-bot-supervisor-token-for-tests")
        .contains("http://localhost:18090");
    assertThat(properties.supervisor().configured()).isTrue();
    assertThat(new CowatchBotProperties(null).supervisor().configured()).isFalse();
  }
}
