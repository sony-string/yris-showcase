package com.yris.core.seo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

/**
 * 앱 HTML 틀 읽기 — 둔 시간 안에는 다시 읽지 않고, 다시 읽기에 실패하면 둔 틀을 쓰고, 한 번도 못 읽었으면 던진다.
 *
 * <p>웹 대신 JDK 내장 {@code HttpServer}가 틀을 준다. 실제 HTTP를 타야 요청 팩토리·응답 처리까지 함께 본다.
 */
class WebPageTemplateTest {

  private static final String TEMPLATE = "<html><body><div id=\"root\"></div></body></html>";

  private HttpServer server;
  private final AtomicInteger requests = new AtomicInteger();
  private volatile int status = 200;
  private volatile String body = TEMPLATE;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/index.html",
        exchange -> {
          requests.incrementAndGet();
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(status, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  @Test
  @DisplayName("글자셋 없이 와도 UTF-8로 읽는다 — 웹 index.html은 text/html로만 나간다")
  void readsUtf8WithoutCharset() {
    body = "<html><head><title>가이드</title></head><body><div id=\"root\"></div></body></html>";

    assertThat(template(Duration.ofMinutes(1)).html()).contains("<title>가이드</title>");
  }

  @Test
  @DisplayName("둔 시간 안에는 다시 읽지 않는다")
  void cachesWithinTtl() {
    WebPageTemplate template = template(Duration.ofMinutes(1));

    assertThat(template.html()).isEqualTo(TEMPLATE);
    assertThat(template.html()).isEqualTo(TEMPLATE);
    assertThat(requests).hasValue(1);
  }

  @Test
  @DisplayName("둔 시간이 지나면 다시 읽어 새 틀을 쓴다")
  void refreshesAfterTtl() {
    WebPageTemplate template = template(Duration.ZERO);
    template.html();
    body = "<html><body><div id=\"root\"></div><!-- 새 틀 --></body></html>";

    assertThat(template.html()).contains("새 틀");
    assertThat(requests).hasValue(2);
  }

  @Test
  @DisplayName("다시 읽기에 실패하면 둔 틀을 그대로 쓴다")
  void fallsBackToCachedOnFailure() {
    WebPageTemplate template = template(Duration.ZERO);
    template.html();
    status = 503;

    assertThat(template.html()).isEqualTo(TEMPLATE);
  }

  @Test
  @DisplayName("한 번도 읽지 못했으면 던진다")
  void throwsWithoutAnyTemplate() {
    status = 503;
    WebPageTemplate template = template(Duration.ofMinutes(1));

    assertThatThrownBy(template::html).isInstanceOf(IllegalStateException.class);
  }

  @Test
  @DisplayName("앱 자리가 없는 문서는 틀로 받지 않는다")
  void rejectsDocumentWithoutRoot() {
    body = "<html><body>점검 중</body></html>";
    WebPageTemplate template = template(Duration.ofMinutes(1));

    assertThatThrownBy(template::html)
        .isInstanceOf(IllegalStateException.class)
        .cause()
        .hasMessageContaining("id=\"root\"");
  }

  private WebPageTemplate template(Duration ttl) {
    return new WebPageTemplate(
        RestClient.create(),
        "http://127.0.0.1:" + server.getAddress().getPort() + "/index.html",
        ttl);
  }
}
