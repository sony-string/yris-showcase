package com.yris.admin.cowatchbot.service;

import com.yris.admin.common.config.CowatchBotProperties;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 감독 REST 의 HTTP 구현(SPEC-FDH-307-admin-be §3.6).
 *
 * <p>헤더는 {@code X-Bot-Supervisor-Token}과 JSON {@code Accept}·{@code Content-Type}뿐이다 — {@code
 * Origin}을 싣지 않는다. 주소나 토큰이 비면 요청하지 않고 「쓸 수 없음」이다.
 *
 * <p><strong>로그에는 메서드·경로·상태 또는 예외 클래스·걸린 ms 만 쓴다</strong> — 요청·응답 본문(봇 추가·실행 본문에 시스템 계정 첫 RT 가
 * 실린다)과 토큰은 쓰지 않는다. 연결 실패·시간 초과·5xx 는 WARN, 약속과 다른 응답(401·400·404 {@code not-found}·그 밖 상태·깨진
 * JSON·최상위 모양)은 ERROR 다.
 */
@Component
public class HttpBotSupervisorClient implements BotSupervisorClient {

  static final String TOKEN_HEADER = "X-Bot-Supervisor-Token";

  private static final Logger LOG = LoggerFactory.getLogger(HttpBotSupervisorClient.class);
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final RestClient restClient;
  private final CowatchBotProperties.Supervisor supervisor;

  public HttpBotSupervisorClient(
      @Qualifier("botSupervisorRestClient") RestClient restClient,
      CowatchBotProperties properties) {
    this.restClient = restClient;
    this.supervisor = properties.supervisor();
  }

  @Override
  public Reply<BotsPage> listBots() {
    return call(
        HttpMethod.GET,
        "/bots",
        null,
        EnumSet.noneOf(Outcome.class),
        node ->
            new BotsPage(instanceId(node), startedAt(node), elements(node.get("bots"), "bots")));
  }

  @Override
  public Reply<BotPage> getBot(UUID botId) {
    return call(
        HttpMethod.GET,
        botPath(botId),
        null,
        EnumSet.of(Outcome.NOT_FOUND),
        node ->
            new BotPage(
                instanceId(node),
                startedAt(node),
                object(node.get("bot"), "bot"),
                elements(node.get("records"), "records")));
  }

  @Override
  public Reply<Accepted> createBot(
      UUID userUid, String refreshToken, BotSettings settings, String actor) {
    return create(userUid, refreshToken, settings, actor);
  }

  @Override
  public Reply<Accepted> createScheduledBot(
      UUID userUid, String refreshToken, ScheduledBotSettings settings, String actor) {
    return create(userUid, refreshToken, settings, actor);
  }

  /** 봇 추가 본문 — {@code settings}는 그 record 를 그대로 직렬화한다(칸 이름이 계약). */
  private Reply<Accepted> create(UUID userUid, String refreshToken, Object settings, String actor) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("userUid", userUid.toString());
    body.put("refreshToken", refreshToken);
    body.put("settings", settings);
    body.put("actor", actor);
    return call(HttpMethod.POST, "/bots", body, EnumSet.of(Outcome.ACCOUNT_IN_USE), this::accepted);
  }

  @Override
  public Reply<Accepted> startBot(UUID botId, String refreshToken) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("refreshToken", refreshToken);
    return call(
        HttpMethod.POST,
        botPath(botId) + "/start",
        body,
        EnumSet.of(Outcome.NOT_FOUND, Outcome.RUNNING),
        this::accepted);
  }

  @Override
  public Reply<Accepted> stopBot(UUID botId) {
    return call(
        HttpMethod.POST,
        botPath(botId) + "/stop",
        Map.of(),
        EnumSet.of(Outcome.NOT_FOUND),
        this::accepted);
  }

  @Override
  public Reply<Accepted> updateSettings(
      UUID botId, BotSettings settings, ApplyMode applyMode, String actor) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("settings", settings);
    body.put("applyMode", applyMode == null ? null : applyMode.name());
    body.put("actor", actor);
    return call(
        HttpMethod.PUT,
        botPath(botId) + "/settings",
        body,
        EnumSet.of(Outcome.NOT_FOUND),
        this::accepted);
  }

  @Override
  public Reply<Accepted> deleteBot(UUID botId) {
    return call(
        HttpMethod.DELETE,
        botPath(botId),
        null,
        EnumSet.of(Outcome.NOT_FOUND, Outcome.RUNNING),
        this::accepted);
  }

  private Accepted accepted(JsonNode node) {
    return new Accepted(instanceId(node), object(node.get("bot"), "bot"));
  }

  private static String botPath(UUID botId) {
    // UUID 의 문자열 표기는 늘 소문자다 — 감독에는 소문자로 보낸다(SPEC §3.1).
    return "/bots/" + botId;
  }

  /**
   * 한 번 부르고 갈래를 나눈다.
   *
   * @param expected 이 경로에서 약속된 4xx 갈래 — 밖의 4xx 는 「쓸 수 없음」(ERROR)
   */
  private <T> Reply<T> call(
      HttpMethod method,
      String path,
      Map<String, Object> body,
      Set<Outcome> expected,
      Function<JsonNode, T> parse) {
    if (!supervisor.configured()) {
      LOG.warn("봇 서버 감독 설정이 비었다 — 요청하지 않음. {} {}", method, path);
      return Reply.of(Outcome.UNAVAILABLE);
    }
    long started = System.nanoTime();
    Exchange exchange;
    try {
      RestClient.RequestBodySpec request =
          restClient
              .method(method)
              .uri(path)
              .header(TOKEN_HEADER, supervisor.token())
              .accept(MediaType.APPLICATION_JSON);
      if (body != null) {
        request.contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(body));
      }
      exchange =
          request.exchange(
              (req, res) -> new Exchange(res.getStatusCode().value(), read(res.getBody())), true);
    } catch (RestClientException | UncheckedIOException exception) {
      LOG.warn(
          "봇 서버 감독 쓸 수 없음 — {} {} exception={} elapsedMs={}",
          method,
          path,
          rootCauseName(exception),
          elapsedMs(started));
      return Reply.of(Outcome.UNAVAILABLE);
    }
    return classify(method, path, exchange, expected, parse, elapsedMs(started));
  }

  private <T> Reply<T> classify(
      HttpMethod method,
      String path,
      Exchange exchange,
      Set<Outcome> expected,
      Function<JsonNode, T> parse,
      long elapsedMs) {
    int status = exchange.status();
    if (status >= 200 && status < 300) {
      try {
        T parsed = parse.apply(readObject(exchange.body()));
        LOG.debug("봇 서버 감독 — {} {} status={} elapsedMs={}", method, path, status, elapsedMs);
        return Reply.ok(parsed);
      } catch (ShapeException exception) {
        LOG.error(
            "봇 서버 감독 응답 모양이 다름 — {} {} status={} field={} elapsedMs={}",
            method,
            path,
            status,
            exception.getMessage(),
            elapsedMs);
        return Reply.of(Outcome.UNAVAILABLE);
      }
    }
    if (status >= 500) {
      LOG.warn("봇 서버 감독 쓸 수 없음 — {} {} status={} elapsedMs={}", method, path, status, elapsedMs);
      return Reply.of(Outcome.UNAVAILABLE);
    }
    Outcome outcome = conflictOf(status, slugOf(exchange.body()));
    if (outcome != null && expected.contains(outcome)) {
      LOG.info("봇 서버 감독 — {} {} status={} elapsedMs={}", method, path, status, elapsedMs);
      return Reply.of(outcome);
    }
    LOG.error("봇 서버 감독 응답이 약속과 다름 — {} {} status={} elapsedMs={}", method, path, status, elapsedMs);
    return Reply.of(Outcome.UNAVAILABLE);
  }

  private static Outcome conflictOf(int status, String slug) {
    if (status == 404 && "bot-not-found".equals(slug)) {
      return Outcome.NOT_FOUND;
    }
    if (status == 409 && "bot-running".equals(slug)) {
      return Outcome.RUNNING;
    }
    if (status == 409 && "bot-account-in-use".equals(slug)) {
      return Outcome.ACCOUNT_IN_USE;
    }
    return null;
  }

  private static String slugOf(String body) {
    try {
      JsonNode node = JSON.readTree(body == null ? "" : body);
      JsonNode type = node == null ? null : node.get("type");
      return type != null && type.isString() ? type.asString() : null;
    } catch (JacksonException exception) {
      return null;
    }
  }

  private static JsonNode readObject(String body) {
    try {
      JsonNode node = JSON.readTree(body == null ? "" : body);
      if (node == null || !node.isObject()) {
        throw new ShapeException("body");
      }
      return node;
    } catch (JacksonException exception) {
      throw new ShapeException("body");
    }
  }

  private static String instanceId(JsonNode node) {
    JsonNode value = node.get("instanceId");
    if (value == null || !value.isString()) {
      throw new ShapeException("instanceId");
    }
    return value.asString();
  }

  private static String startedAt(JsonNode node) {
    JsonNode value = node.get("startedAt");
    if (value == null || !value.isString()) {
      throw new ShapeException("startedAt");
    }
    try {
      Instant.parse(value.asString());
    } catch (DateTimeParseException exception) {
      throw new ShapeException("startedAt");
    }
    return value.asString();
  }

  private static JsonNode object(JsonNode value, String field) {
    if (value == null || !value.isObject()) {
      throw new ShapeException(field);
    }
    return value;
  }

  private static List<JsonNode> elements(JsonNode value, String field) {
    if (value == null || !value.isArray()) {
      throw new ShapeException(field);
    }
    List<JsonNode> items = new ArrayList<>(value.size());
    value.forEach(items::add);
    return items;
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

  private static long elapsedMs(long started) {
    return (System.nanoTime() - started) / 1_000_000;
  }

  /** 상태와 본문 원문 — 본문은 로그에 쓰지 않는다. */
  private record Exchange(int status, String body) {
    @Override
    public String toString() {
      return "Exchange[status=" + status + "]";
    }
  }

  /** 최상위 칸 모양 위반 — 메시지는 칸 이름뿐이다. */
  private static final class ShapeException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    ShapeException(String field) {
      super(field, null, false, false);
    }
  }
}
