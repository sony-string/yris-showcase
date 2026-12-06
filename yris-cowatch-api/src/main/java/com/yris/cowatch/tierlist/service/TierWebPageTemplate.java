package com.yris.cowatch.tierlist.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 앱 HTML 틀 — 웹 배포가 올린 {@code index.html}을 읽어 1분 동안 둔다(core-api {@code WebPageTemplate}과 같은 규칙).
 *
 * <p>틀을 이 서버에 복사해 두지 않고 웹 주소에서 읽는다. 웹을 배포하면 자바스크립트·CSS 파일 이름이 바뀌는데, 틀이 그 이름을 담고 있어서다. 다시 읽기에 실패하면 둔
 * 틀을 1분 더 쓴다 — 웹 배포는 옛 {@code assets/*}를 지우지 않으므로 옛 틀로 만든 HTML도 깨지지 않는다.
 *
 * <p>한 번도 읽지 못했으면 503이다. CloudFront가 그 응답을 S3의 앱 HTML로 바꿔 낸다.
 */
@Slf4j
@Component
class TierWebPageTemplate {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
  private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration TTL = Duration.ofMinutes(1);

  /** 앱이 그려질 자리 — 틀에 이게 없으면 웹 index.html이 아니다. */
  static final String ROOT_MARKER = "id=\"root\"";

  private final HttpClient client;
  private final URI url;
  private final Duration ttl;
  private volatile Cached cached;

  @Autowired
  TierWebPageTemplate(TierWebPageProperties properties) {
    this(
        // HTTP/1.1로 고정한다 — 기본값(HTTP/2)은 http 주소에 h2c 업그레이드를 청하는데,
        // 로컬 웹 dev 서버(Vite)는 그 요청에 답하지 않아 응답 제한 시간에 걸린다.
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(CONNECT_TIMEOUT)
            .build(),
        URI.create(properties.origin() + "/index.html"),
        TTL);
  }

  TierWebPageTemplate(HttpClient client, URI url, Duration ttl) {
    this.client = client;
    this.url = url;
    this.ttl = ttl;
  }

  /** 지금 쓸 틀 — 둔 시간이 지났으면 다시 읽는다. */
  String html() {
    Cached current = cached;
    Instant now = Instant.now();
    if (current != null && now.isBefore(current.expiresAt())) {
      return current.html();
    }
    try {
      String html = fetch();
      cached = new Cached(html, now.plus(ttl));
      return html;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      return fallback(current, now, interrupted);
    } catch (IOException | RuntimeException readFailed) {
      return fallback(current, now, readFailed);
    }
  }

  private String fetch() throws IOException, InterruptedException {
    HttpResponse<byte[]> response =
        client.send(
            HttpRequest.newBuilder(url).timeout(RESPONSE_TIMEOUT).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
    if (response.statusCode() != 200) {
      throw new IOException("앱 HTML 틀 응답이 " + response.statusCode() + "입니다");
    }
    // 웹 index.html은 글자셋 없이 text/html로 나간다 — 웹 빌드가 UTF-8로 쓴다.
    String html = new String(response.body(), StandardCharsets.UTF_8);
    if (!html.contains(ROOT_MARKER)) {
      throw new IOException("앱 HTML 틀에 앱 자리(" + ROOT_MARKER + ")가 없습니다");
    }
    return html;
  }

  /** 둔 틀이 있으면 1분 더 쓰고(실패한 틀 주소를 요청마다 두드리지 않게), 없으면 503이다. */
  private String fallback(Cached current, Instant now, Exception cause) {
    if (current != null) {
      log.warn("앱 HTML 틀을 다시 읽지 못해 둔 틀을 씁니다: url={}", url, cause);
      cached = new Cached(current.html(), now.plus(ttl));
      return current.html();
    }
    log.warn("앱 HTML 틀을 읽지 못했습니다: url={}", url, cause);
    throw new TierException(TierErrorCode.WEB_PAGE_UNAVAILABLE);
  }

  private record Cached(String html, Instant expiresAt) {}
}
