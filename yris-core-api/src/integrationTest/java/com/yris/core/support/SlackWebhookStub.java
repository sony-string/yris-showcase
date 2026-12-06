package com.yris.core.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Slack Incoming Webhook 스텁 — 받은 본문을 모아 두고, 원하면 실패로 떨어뜨린다.
 *
 * <p>JDK 내장 {@code HttpServer}를 쓰는 것은 Google 스텁과 같은 이유다: 실제 HTTP 를 타야 WebClient 배선·직렬화까지 함께 검증된다.
 *
 * <p>알림은 응답 경로 밖에서 도는 비동기라, 테스트는 「보냈는지」를 기다려서 확인해야 한다 — 그 대기는 호출자 몫이다.
 */
public final class SlackWebhookStub {

  private static final List<String> RECEIVED = new CopyOnWriteArrayList<>();
  private static final AtomicInteger FAILURES_REMAINING = new AtomicInteger();
  private static final HttpServer SERVER = start();

  private SlackWebhookStub() {}

  /** 기본 채널 웹훅을 스텁으로 덮는다 — slug 별 매핑이 없으면 전 카테고리가 이리로 온다. */
  public static void register(DynamicPropertyRegistry registry) {
    registry.add(
        "yris.inquiry.slack.webhook-urls.default",
        () -> "http://localhost:" + SERVER.getAddress().getPort() + "/webhook");
  }

  /**
   * 회원가입 알림 웹훅(SPEC-FDH-300)도 같은 스텁으로 덮는다. 인증 통합 테스트 바탕이 늘 같은 값을 등록하므로 컨텍스트가 갈라지지 않는다 — 컨텍스트가 늘어
   * 캐시에서 밀려나면 그 컨텍스트가 닫히며 공유 컨테이너(빈으로 등록돼 있다)까지 멈춘다. 알림 스위치가 기본으로 꺼져 있어 다른 인증 테스트의 가입은 웹훅을 부르지 않는다.
   */
  public static void registerSignup(DynamicPropertyRegistry registry) {
    registry.add(
        "yris.signup.slack-webhook-url",
        () -> "http://localhost:" + SERVER.getAddress().getPort() + "/webhook");
  }

  public static void reset() {
    RECEIVED.clear();
    FAILURES_REMAINING.set(0);
  }

  /** 다음 {@code times} 번의 발송을 500 으로 떨어뜨린다 — 재시도 거동을 보는 재료다. */
  public static void failNext(int times) {
    FAILURES_REMAINING.set(times);
  }

  /** 받은 본문 전부(발송 순서). 실패로 떨어뜨린 요청도 받은 것으로 센다. */
  public static List<String> received() {
    return List.copyOf(RECEIVED);
  }

  private static HttpServer start() {
    try {
      HttpServer server =
          HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/webhook", SlackWebhookStub::handle);
      server.setExecutor(Executors.newCachedThreadPool());
      server.start();
      return server;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static void handle(HttpExchange exchange) throws IOException {
    RECEIVED.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
    int status =
        FAILURES_REMAINING.getAndUpdate(remaining -> Math.max(0, remaining - 1)) > 0 ? 500 : 200;
    byte[] body = (status == 200 ? "ok" : "server error").getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(status, body.length);
    try (OutputStream responseBody = exchange.getResponseBody()) {
      responseBody.write(body);
    }
  }
}
