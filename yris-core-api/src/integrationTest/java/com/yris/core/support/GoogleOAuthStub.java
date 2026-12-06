package com.yris.core.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Google 토큰·userinfo 엔드포인트 스텁 (SPEC §6 — 통합 테스트는 스텁 서버로 대체).
 *
 * <p>JDK 내장 {@code HttpServer}를 쓰는 것은 의존성을 늘리지 않기 위해서다 — 실제 HTTP를 타므로 WebClient 배선·타임아웃·JSON 매핑까지
 * 함께 검증된다(mock 객체로는 그 구간이 통째로 빠진다).
 *
 * <p>서버는 JVM 하나에 하나뿐이다(정적). 테스트 클래스마다 같은 URL을 등록하므로 Spring 컨텍스트 캐시가 갈라지지 않는다.
 */
public final class GoogleOAuthStub {

  private static final HttpServer SERVER = start();

  private static volatile String sub = "google-sub-1";
  private static volatile String name = "김영표";
  private static volatile String email = "member@example.com";
  private static volatile String picture = "https://cdn.example/p.png";

  /** {@code null}이면 응답에서 {@code email_verified} 항목 자체를 뺀다. */
  private static volatile Boolean emailVerified = true;

  private static volatile boolean tokenExchangeFails;

  private GoogleOAuthStub() {}

  /** 스텁 URL을 provider 설정에 덮어씌운다. 인가 화면 URL은 브라우저 몫이라 바꾸지 않는다. */
  public static void register(DynamicPropertyRegistry registry) {
    String base = "http://localhost:" + SERVER.getAddress().getPort();
    registry.add("yris.auth.oauth.providers.google.token-uri", () -> base + "/token");
    registry.add("yris.auth.oauth.providers.google.user-info-uri", () -> base + "/userinfo");
  }

  public static void reset() {
    sub = "google-sub-1";
    name = "김영표";
    email = "member@example.com";
    picture = "https://cdn.example/p.png";
    emailVerified = true;
    tokenExchangeFails = false;
  }

  public static String currentSub() {
    return sub;
  }

  public static void profile(String newSub, String newName, String newEmail, String newPicture) {
    sub = newSub;
    name = newName;
    email = newEmail;
    picture = newPicture;
  }

  /** userinfo의 이메일 인증 여부 — {@code null}이면 항목을 빼고 응답한다. */
  public static void emailVerified(Boolean value) {
    emailVerified = value;
  }

  /** 코드 교환을 4xx로 떨어뜨린다 — 케이스 6. */
  public static void failTokenExchange() {
    tokenExchangeFails = true;
  }

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/token", GoogleOAuthStub::handleToken);
      server.createContext("/userinfo", GoogleOAuthStub::handleUserInfo);
      server.setExecutor(Executors.newCachedThreadPool());
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void handleToken(HttpExchange exchange) throws IOException {
    if (tokenExchangeFails) {
      respond(exchange, 400, "{\"error\":\"invalid_grant\"}");
      return;
    }
    respond(exchange, 200, "{\"access_token\":\"stub-access-token\",\"token_type\":\"Bearer\"}");
  }

  private static void handleUserInfo(HttpExchange exchange) throws IOException {
    String verified =
        emailVerified == null ? "" : ",\"email_verified\":%s".formatted(emailVerified);
    respond(
        exchange,
        200,
        "{\"sub\":\"%s\",\"name\":\"%s\",\"email\":\"%s\",\"picture\":\"%s\"%s}"
            .formatted(sub, name, email, picture, verified));
  }

  private static void respond(HttpExchange exchange, int status, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream responseBody = exchange.getResponseBody()) {
      responseBody.write(bytes);
    }
  }
}
