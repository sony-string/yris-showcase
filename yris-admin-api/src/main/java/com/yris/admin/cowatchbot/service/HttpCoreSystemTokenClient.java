package com.yris.admin.cowatchbot.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * core 시스템 계정 첫 RT 클라이언트(SPEC-FDH-336-admin-be §3.5) — 내부 포트 경로를 한 번 부르고 결과를 {@link
 * SystemTokenOutcome}으로 나눈다. 다시 시도하지 않는다 — 부를 때마다 새 RT 가 나와 실패한 값이 쓰이지 않은 채 남는다.
 *
 * <p>본문·쿠키·{@code Authorization}·{@code Origin}을 싣지 않는다 — 내부 포트는 보안 그룹으로 막는다(SD-15). 200 본문은 {@code
 * refreshToken}만 읽고 {@code expiresAt}과 그 밖 칸은 읽지 않는다.
 *
 * <p><strong>로그는 INFO 한 줄 — 경로·결과 갈래·상태·걸린 ms 만 쓴다</strong>. 토큰 값과 본문은 쓰지 않는다(NFR-1).
 */
@Component
public class HttpCoreSystemTokenClient implements CoreSystemTokenClient {

  static final String PATH = "/v1/internal/system-accounts/%s/refresh-tokens";
  static final String ACCOUNT_GONE_SLUG = "system-account-not-found";

  private static final Logger LOG = LoggerFactory.getLogger(HttpCoreSystemTokenClient.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final RestClient restClient;

  public HttpCoreSystemTokenClient(@Qualifier("coreInternalRestClient") RestClient restClient) {
    this.restClient = restClient;
  }

  @Override
  public SystemTokenOutcome issue(UUID uid) {
    String path = PATH.formatted(uid);
    long started = System.nanoTime();
    Integer status = null;
    SystemTokenOutcome outcome;
    try {
      Exchange exchange =
          restClient
              .post()
              .uri(path)
              .accept(MediaType.APPLICATION_JSON)
              .exchange(
                  (request, response) ->
                      new Exchange(response.getStatusCode().value(), read(response.getBody())),
                  true);
      status = exchange.status();
      outcome = classify(exchange.status(), exchange.body());
    } catch (RestClientException | UncheckedIOException exception) {
      outcome = new SystemTokenOutcome.Unavailable(rootCauseName(exception));
    }
    LOG.info(
        "core 첫 RT — POST {} outcome={} status={} elapsedMs={}",
        path,
        outcome.getClass().getSimpleName(),
        status == null ? "-" : status,
        (System.nanoTime() - started) / 1_000_000);
    return outcome;
  }

  /** 응답 갈래 나누기(케이스 56). 패키지 공개는 단위 테스트용이다. */
  static SystemTokenOutcome classify(int status, String body) {
    if (status == 200) {
      JsonNode token = field(body, "refreshToken");
      if (token == null || !token.isString() || token.asString().isEmpty()) {
        return new SystemTokenOutcome.Unavailable(String.valueOf(status));
      }
      return new SystemTokenOutcome.Issued(token.asString());
    }
    if (status == 404) {
      JsonNode type = field(body, "type");
      if (type != null && type.isString() && ACCOUNT_GONE_SLUG.equals(type.asString())) {
        return new SystemTokenOutcome.AccountGone();
      }
    }
    return new SystemTokenOutcome.Unavailable(String.valueOf(status));
  }

  /** 최상위 객체의 칸 하나 — 깨진 JSON·객체가 아닌 본문은 null. */
  private static JsonNode field(String body, String name) {
    if (body == null || body.isBlank()) {
      return null;
    }
    try {
      JsonNode node = JSON.readTree(body);
      return node != null && node.isObject() ? node.get(name) : null;
    } catch (JacksonException exception) {
      return null;
    }
  }

  private static String read(InputStream body) {
    try (body) {
      return new String(body.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException exception) {
      throw new UncheckedIOException(exception);
    }
  }

  /** 감싼 예외 말고 원인 클래스 이름 — 연결 거부와 시간 초과를 가린다. 메시지는 쓰지 않는다. */
  private static String rootCauseName(Throwable exception) {
    Throwable cause = exception;
    while (cause.getCause() != null) {
      cause = cause.getCause();
    }
    return cause.getClass().getSimpleName();
  }

  /** 상태와 본문 원문 — 본문에 토큰이 실리므로 {@link #toString()}에 싣지 않는다. */
  private record Exchange(int status, String body) {
    @Override
    public String toString() {
      return "Exchange[status=" + status + "]";
    }
  }
}
