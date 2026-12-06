package com.yris.cowatch.tierlist.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 앱 HTML 틀 읽기 — SPEC-FDH-392-og-page 케이스 6·7. 틀 주소는 테스트 HTTP 서버다. */
class TierWebPageTemplateTest {

  static final String TEMPLATE =
      "<!doctype html><html><head><title>Yris</title></head><body><div id=\"root\"></div></body></html>";

  private HttpServer server;
  private volatile int status = 200;
  private volatile String body = TEMPLATE;
  private volatile String upgrade;

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/index.html",
        exchange -> {
          upgrade = exchange.getRequestHeaders().getFirst("Upgrade");
          // 웹 배포처럼 글자셋 없이 낸다.
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().set("Content-Type", "text/html");
          exchange.sendResponseHeaders(status, bytes.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
          }
        });
    server.start();
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  TierWebPageTemplate template(Duration ttl) {
    return new TierWebPageTemplate(
        HttpClient.newHttpClient(),
        URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/index.html"),
        ttl);
  }

  @Test
  @DisplayName("틀을 h2c 업그레이드 없이 HTTP/1.1로 읽는다 — 로컬 웹 dev 서버는 업그레이드 요청에 답하지 않는다")
  void readsWithoutH2cUpgrade() {
    TierWebPageTemplate template =
        new TierWebPageTemplate(
            new TierWebPageProperties("http://127.0.0.1:" + server.getAddress().getPort()));

    assertThat(template.html()).contains("id=\"root\"");
    assertThat(upgrade).isNull();
  }

  @Test
  @DisplayName("글자셋 없는 틀을 UTF-8로 읽는다")
  void readsUtf8WithoutCharset() {
    body = TEMPLATE.replace("<title>Yris</title>", "<title>이리스</title>");

    assertThat(template(Duration.ofMinutes(1)).html()).contains("<title>이리스</title>");
  }

  @Test
  @DisplayName("틀 주소가 처음부터 5xx면 503 web-page-unavailable이다")
  void unavailableWithoutAnyTemplate() {
    status = 500;

    assertThatThrownBy(() -> template(Duration.ofMinutes(1)).html())
        .isInstanceOfSatisfying(
            TierException.class,
            unavailable ->
                assertThat(unavailable.errorCode()).isEqualTo(TierErrorCode.WEB_PAGE_UNAVAILABLE));
  }

  @Test
  @DisplayName("한 번 읽은 뒤 5xx면 둔 틀을 쓴다")
  void keepsCachedTemplateWhenRefreshFails() {
    TierWebPageTemplate template = template(Duration.ZERO);
    String first = template.html();
    status = 503;
    body = "점검 중";

    assertThat(template.html()).isEqualTo(first);
  }

  @Test
  @DisplayName("틀에 <div id=\"root\">가 없으면 503 web-page-unavailable이다")
  void rejectsTemplateWithoutRoot() {
    body = "<html><body>점검 중</body></html>";

    assertThatThrownBy(() -> template(Duration.ofMinutes(1)).html())
        .isInstanceOf(TierException.class);
  }
}
