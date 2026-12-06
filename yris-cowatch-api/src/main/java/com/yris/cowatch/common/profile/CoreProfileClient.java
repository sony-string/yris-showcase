package com.yris.cowatch.common.profile;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * core 내부 프로필 API({@code GET /v1/internal/users/profiles?ids=})를 부른다 — 호출 한 번이 재시도를 합쳐 300ms를 넘지
 * 않는다.
 *
 * <p>연결 100ms·읽기 200ms다. 재시도는 연결이 즉시 거부된 경우(core 재배포 중 옛 IP)만 한 번이고, 첫 시도에 쓴 시간만큼 줄인 제한 시간으로 한다. 제한
 * 시간 초과는 재시도하지 않는다 — 느린 core를 한 번 더 기다리면 채팅 방송 스레드와 요청 스레드가 그만큼 더 묶인다.
 *
 * <p>JDK HTTP 클라이언트를 직접 쓴다. 시도마다 남은 시간으로 제한 시간을 다시 잡아야 하는데, 요청 팩터리 하나에 제한 시간이 고정되는 방식으로는 그것이 번거롭다.
 * 추적 헤더는 Datadog 에이전트가 이 클라이언트에 싣는다.
 */
class CoreProfileClient {

  static final Duration CONNECT_TIMEOUT = Duration.ofMillis(100);
  static final Duration READ_TIMEOUT = Duration.ofMillis(200);
  static final Duration CALL_BUDGET = Duration.ofMillis(300);

  /** 요청 한 번 — 테스트가 연결 거부 같은 실패 순서를 흉내 낼 수 있게 한 겹을 둔다. */
  interface Transport {

    /**
     * @param uri 요청 주소
     * @param timeout 이 시도의 응답 제한 시간
     * @return 응답 본문 — 200이 아니면 예외
     */
    String get(URI uri, Duration timeout) throws IOException, InterruptedException;
  }

  private final String baseUrl;
  private final Transport transport;
  private final JsonMapper jsonMapper;

  CoreProfileClient(String baseUrl, JsonMapper jsonMapper) {
    this(baseUrl, jdkTransport(), jsonMapper);
  }

  CoreProfileClient(String baseUrl, Transport transport, JsonMapper jsonMapper) {
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.transport = transport;
    this.jsonMapper = jsonMapper;
  }

  /**
   * 사용자 100명까지의 닉네임을 한 번에 받는다.
   *
   * @return 응답에 있는 사용자만 — 탈퇴·없는 사용자는 빠진다
   * @throws CoreProfileUnavailableException 두 시도가 모두 실패했거나 제한 시간을 넘겼으면
   */
  Map<UUID, DisplayName> fetch(List<UUID> userIds) {
    URI uri =
        URI.create(
            baseUrl
                + "/v1/internal/users/profiles?ids="
                + userIds.stream().map(UUID::toString).collect(Collectors.joining(",")));
    long started = System.nanoTime();
    try {
      return parse(transport.get(uri, READ_TIMEOUT));
    } catch (ConnectException refused) {
      // 연결 제한 시간 초과(HttpConnectTimeoutException)는 ConnectException이 아니라 여기 오지 않는다 — 즉시 거부만 재시도한다.
      // JDK HttpClient는 연결 거부를 안에서 이미 한 번 다시 시도한 뒤에 이 예외를 던진다(실측). 여기의 재시도는 그 위에 한 번 더이고,
      // 남은 예산 안에서만 한다.
      Duration remaining = CALL_BUDGET.minus(Duration.ofNanos(System.nanoTime() - started));
      if (remaining.isNegative() || remaining.isZero()) {
        throw new CoreProfileUnavailableException("core refused and no time left", refused);
      }
      return retry(uri, remaining.compareTo(READ_TIMEOUT) < 0 ? remaining : READ_TIMEOUT);
    } catch (IOException | InterruptedException | RuntimeException e) {
      restoreInterrupt(e);
      throw new CoreProfileUnavailableException("core profile call failed", e);
    }
  }

  private Map<UUID, DisplayName> retry(URI uri, Duration timeout) {
    try {
      return parse(transport.get(uri, timeout));
    } catch (IOException | InterruptedException | RuntimeException e) {
      restoreInterrupt(e);
      throw new CoreProfileUnavailableException("core profile retry failed", e);
    }
  }

  private Map<UUID, DisplayName> parse(String body) {
    JsonNode items = jsonMapper.readTree(body).get("items");
    Map<UUID, DisplayName> names = new HashMap<>();
    if (items == null) {
      return names;
    }
    for (JsonNode item : items) {
      UUID userId = UUID.fromString(item.get("userId").asString());
      names.put(
          userId, new DisplayName(userId, text(item, "nickname"), text(item, "nicknameCode")));
    }
    return names;
  }

  private static String text(JsonNode item, String field) {
    JsonNode value = item.get(field);
    return value == null || value.isNull() ? null : value.asString();
  }

  private static void restoreInterrupt(Exception e) {
    if (e instanceof InterruptedException) {
      Thread.currentThread().interrupt();
    }
  }

  private static Transport jdkTransport() {
    HttpClient client = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    return (uri, timeout) -> {
      HttpResponse<String> response =
          client.send(
              HttpRequest.newBuilder(uri)
                  .timeout(timeout)
                  .header("Accept", "application/json")
                  .GET()
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      if (response.statusCode() != 200) {
        throw new IOException("core responded " + response.statusCode());
      }
      return response.body();
    };
  }

  /** core 호출 실패 — 해소기가 받아 이전 값으로 대신하고 차단을 건다. */
  static final class CoreProfileUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    CoreProfileUnavailableException(String message, Throwable cause) {
      super(message, cause);
    }

    /** 제한 시간 초과였는지 — 로그를 가르는 데만 쓴다. */
    boolean timedOut() {
      for (Throwable t = getCause(); t != null; t = t.getCause()) {
        if (t instanceof HttpTimeoutException) {
          return true;
        }
      }
      return false;
    }
  }
}
