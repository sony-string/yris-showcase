package com.yris.core.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * OpenAI Decisions API({@code POST /v1/decisions}) 스텁 — 받은 요청을 모아 두고, 정해 둔 상태·본문으로 답한다.
 *
 * <p>JDK 내장 {@code HttpServer}를 쓰는 것은 Google 스텁과 같은 이유다: 실제 HTTP를 타야 RestClient 배선·키 헤더·직렬화까지 함께
 * 검증된다.
 *
 * <p>{@link #holdUntil(int)}는 동시 저장 케이스용이다. 정한 수만큼 요청이 모일 때까지 답을 미뤄, 두 저장이 모두 판정 단계에 들어와 있는 순간을
 * 만든다. 판정기의 제한 시간(5초)보다 짧게만 기다린다.
 *
 * <p>{@link #delayHeaders}·{@link #delayBody}는 판정 한 번 전체 제한 시간 케이스용이다. 헤더를 늦게 주거나, 헤더와 본문 첫 바이트를
 * 곧바로 준 뒤 나머지 본문을 늦게 준다.
 */
public final class OpenAiDecisionsStub {

  /** 판정기가 싣는 질문 이름 셋 — 응답의 answers가 세 이름을 하나씩 담아야 판정기가 읽는다. */
  public static final String INAPPROPRIATE_QUESTION = "inappropriate_nickname";

  public static final String POLITICAL_QUESTION = "political_nickname";

  public static final String IMPERSONATION_QUESTION = "impersonation_nickname";

  /** 따로 정하지 않은 질문의 확률 — 기준값(0.7)보다 한참 낮다. */
  private static final double LOW = 0.01;

  private static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
  private static final HttpServer SERVER = start();

  private static volatile int status = 200;
  private static volatile String body = predicates(0.1, 0.1, 0.1);
  private static volatile CountDownLatch hold = new CountDownLatch(0);
  private static volatile Duration headerDelay = Duration.ZERO;
  private static volatile Duration bodyDelay = Duration.ZERO;

  private OpenAiDecisionsStub() {}

  /** 판정기 오리진을 스텁으로 덮는다. 경로({@code /v1/decisions})는 판정기가 붙인다. */
  public static void register(DynamicPropertyRegistry registry) {
    registry.add(
        "yris.users.nickname-ai.base-url",
        () -> "http://localhost:" + SERVER.getAddress().getPort());
  }

  public static void reset() {
    RECEIVED.clear();
    status = 200;
    body = predicates(0.1, 0.1, 0.1);
    hold = new CountDownLatch(0);
    headerDelay = Duration.ZERO;
    bodyDelay = Duration.ZERO;
  }

  /** 다음 요청부터 응답 헤더를 이만큼 늦게 준다. */
  public static void delayHeaders(Duration delay) {
    headerDelay = delay;
  }

  /** 다음 요청부터 헤더와 본문 첫 바이트는 곧바로 주고, 나머지 본문을 이만큼 늦게 준다. */
  public static void delayBody(Duration delay) {
    bodyDelay = delay;
  }

  /** 다음 요청부터 부적절 질문은 이 확률, 나머지 두 질문은 낮은 확률로 답한다. */
  public static void answerProbability(double probability) {
    answerProbabilities(probability, LOW, LOW);
  }

  /** 다음 요청부터 세 질문에 각각 이 확률의 predicate 답을 준다. */
  public static void answerProbabilities(
      double inappropriate, double political, double impersonation) {
    status = 200;
    body = predicates(inappropriate, political, impersonation);
  }

  /** 다음 요청부터 이 본문 그대로 200으로 답한다 — 답 거부·형식 이상처럼 정해진 모양 밖의 답을 줄 때 쓴다. */
  public static void answerJson(String json) {
    status = 200;
    body = json;
  }

  /** 다음 요청부터 이 상태로 답한다 — 본문은 OpenAI 오류 모양이다. */
  public static void failWith(int httpStatus) {
    status = httpStatus;
    body = "{\"error\":{\"message\":\"stub failure\",\"type\":\"server_error\"}}";
  }

  /** 요청이 {@code count}개 모일 때까지 답을 미룬다(최대 2초). */
  public static void holdUntil(int count) {
    hold = new CountDownLatch(count);
  }

  public static List<Received> received() {
    return List.copyOf(RECEIVED);
  }

  public static String predicates(double inappropriate, double political, double impersonation) {
    return ("{\"answers\":[{\"type\":\"predicate\",\"name\":\"%s\",\"probability\":%s},"
            + "{\"type\":\"predicate\",\"name\":\"%s\",\"probability\":%s},"
            + "{\"type\":\"predicate\",\"name\":\"%s\",\"probability\":%s}]}")
        .formatted(
            INAPPROPRIATE_QUESTION,
            inappropriate,
            POLITICAL_QUESTION,
            political,
            IMPERSONATION_QUESTION,
            impersonation);
  }

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/v1/decisions", OpenAiDecisionsStub::handle);
      server.setExecutor(Executors.newCachedThreadPool());
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void handle(HttpExchange exchange) throws IOException {
    RECEIVED.add(
        new Received(
            exchange.getRequestHeaders().getFirst("Authorization"),
            new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
    CountDownLatch latch = hold;
    latch.countDown();
    try {
      latch.await(2, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    Duration bodyLate = bodyDelay;
    sleep(headerDelay);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    try (OutputStream responseBody = exchange.getResponseBody()) {
      exchange.sendResponseHeaders(status, bytes.length);
      if (bodyLate.isZero()) {
        responseBody.write(bytes);
        return;
      }
      responseBody.write(bytes, 0, 1);
      responseBody.flush();
      sleep(bodyLate);
      responseBody.write(bytes, 1, bytes.length - 1);
    } catch (IOException e) {
      // 늦게 준 사이 판정기가 제한 시간으로 연결을 끊었다 — 기대한 일이다.
    }
  }

  private static void sleep(Duration delay) {
    if (delay.isZero()) {
      return;
    }
    try {
      Thread.sleep(delay.toMillis());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** 받은 요청 하나 — 키 헤더와 본문. */
  public record Received(String authorization, String body) {}
}
