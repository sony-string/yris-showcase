package com.yris.core.seo.service;

import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * 앱 HTML 틀 — 웹 배포가 올린 {@code index.html}을 읽어 잠깐 둔다.
 *
 * <p>틀을 이 서버에 복사해 두지 않고 웹 주소에서 읽는다. 웹을 배포하면 자바스크립트·CSS 파일 이름이 바뀌는데, 틀이 그 이름을 담고 있어서다. 둔 시간이 지나면 다시
 * 읽고, 다시 읽기에 실패하면 둔 틀을 그대로 쓴다 — 웹 배포는 옛 {@code assets/*}를 지우지 않으므로 옛 틀로 만든 HTML도 깨지지 않는다.
 *
 * <p>한 번도 읽지 못했으면 던진다. 가이드 페이지는 5xx로 끝나고, CloudFront가 그 응답을 S3의 앱 HTML로 바꿔 낸다.
 */
@Slf4j
@Component
public class WebPageTemplate {

  private static final Duration TIMEOUT = Duration.ofSeconds(3);

  /** 앱이 그려질 자리 — 틀에 이게 없으면 웹 index.html이 아니다. */
  static final String ROOT_MARKER = "id=\"root\"";

  private final RestClient restClient;
  private final String url;
  private final Duration ttl;
  private volatile Cached cached;

  @Autowired
  public WebPageTemplate(SeoProperties properties) {
    this(
        RestClient.builder().requestFactory(requestFactory()).build(),
        properties.webTemplateUrl(),
        properties.templateTtl());
  }

  WebPageTemplate(RestClient restClient, String url, Duration ttl) {
    this.restClient = restClient;
    this.url = url;
    this.ttl = ttl;
  }

  /** 지금 쓸 틀 — 둔 시간이 지났으면 다시 읽는다. */
  public String html() {
    Cached current = cached;
    Instant now = Instant.now();
    if (current != null && now.isBefore(current.expiresAt())) {
      return current.html();
    }
    try {
      // 웹 index.html은 글자셋 없이 text/html로 나간다 — 문자열로 받으면 ISO-8859-1로 읽혀 한글이 깨진다. 웹 빌드가 UTF-8로 쓴다.
      byte[] bytes = restClient.get().uri(url).retrieve().body(byte[].class);
      String html = bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
      if (html == null || !html.contains(ROOT_MARKER)) {
        throw new IllegalStateException("앱 HTML 틀에 앱 자리(" + ROOT_MARKER + ")가 없습니다: " + url);
      }
      cached = new Cached(html, now.plus(ttl));
      return html;
    } catch (RuntimeException readFailed) {
      if (current != null) {
        log.warn("앱 HTML 틀을 다시 읽지 못해 둔 틀을 씁니다: url={}", url, readFailed);
        return current.html();
      }
      throw new IllegalStateException("앱 HTML 틀을 읽지 못했습니다: " + url, readFailed);
    }
  }

  private static JdkClientHttpRequestFactory requestFactory() {
    JdkClientHttpRequestFactory factory =
        new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
    factory.setReadTimeout(TIMEOUT);
    return factory;
  }

  private record Cached(String html, Instant expiresAt) {}
}
