package com.yris.admin.auth;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Optional;

/**
 * 진짜 HTTP로 어드민 API를 두드리는 최소 클라이언트.
 *
 * <p>쿠키를 자동으로 물지 않는다. 세션 두 개를 동시에 들고 서로 간섭하지 않는지 보려면 어떤 요청이 어떤 식별자를 실었는지를 테스트가 직접 정해야 한다.
 */
final class AdminApiClient {

  private static final String SESSION_COOKIE_NAME = "ADMIN_SESSION";

  /**
   * 한 번의 왕복.
   *
   * @param status 응답 상태코드
   * @param body 본문 그대로
   * @param setCookies 응답이 내려보낸 {@code Set-Cookie} 전부
   */
  record Response(int status, String body, List<String> setCookies) {

    /** 응답이 실어 보낸 세션 쿠키의 {@code 이름=값} 쌍. 없으면 비어 있다. */
    Optional<String> sessionCookie() {
      return setCookies.stream()
          .filter(cookie -> cookie.startsWith(SESSION_COOKIE_NAME + "="))
          .map(cookie -> cookie.split(";", 2)[0])
          .filter(pair -> !pair.equals(SESSION_COOKIE_NAME + "="))
          .findFirst();
    }

    /** 세션 쿠키의 전체 문자열(속성 포함). */
    Optional<String> sessionSetCookie() {
      return setCookies.stream()
          .filter(cookie -> cookie.startsWith(SESSION_COOKIE_NAME + "="))
          .findFirst();
    }
  }

  private final HttpClient httpClient = HttpClient.newHttpClient();
  private final String baseUrl;

  AdminApiClient(int port) {
    this.baseUrl = "http://localhost:" + port;
  }

  Response login(String id, String password) {
    return login(id, password, null);
  }

  /** 이미 들고 있는 세션을 실어 보내는 로그인 — 세션 고정 방어를 확인할 때 쓴다. */
  Response login(String id, String password, String sessionCookie) {
    String body = "{\"id\":%s,\"password\":%s}".formatted(jsonString(id), jsonString(password));
    return send(
        withCookie(
            HttpRequest.newBuilder(uri("/auth/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)),
            sessionCookie));
  }

  Response session(String sessionCookie) {
    return send(withCookie(HttpRequest.newBuilder(uri("/auth/session")).GET(), sessionCookie));
  }

  Response logout(String sessionCookie) {
    return send(
        withCookie(
            HttpRequest.newBuilder(uri("/auth/logout")).POST(HttpRequest.BodyPublishers.noBody()),
            sessionCookie));
  }

  Response get(String path, String sessionCookie) {
    return send(withCookie(HttpRequest.newBuilder(uri(path)).GET(), sessionCookie));
  }

  private HttpRequest.Builder withCookie(HttpRequest.Builder builder, String sessionCookie) {
    return sessionCookie == null ? builder : builder.header("Cookie", sessionCookie);
  }

  private URI uri(String path) {
    return URI.create(baseUrl + path);
  }

  private Response send(HttpRequest.Builder builder) {
    try {
      HttpResponse<String> response =
          httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
      return new Response(
          response.statusCode(), response.body(), response.headers().allValues("set-cookie"));
    } catch (IOException e) {
      throw new IllegalStateException("어드민 API 호출이 실패했다", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("어드민 API 호출이 중단됐다", e);
    }
  }

  private static String jsonString(String value) {
    return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }
}
