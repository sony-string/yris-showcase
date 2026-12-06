package com.yris.core.testsupport;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Langfuse 스텁 — OTel 엔드포인트({@code POST /api/public/otel/v1/traces})와 기록 지우기({@code DELETE
 * /api/public/traces})를 받는다. 받은 요청을 모아 두고, 정해 둔 상태로 답한다. 두 경로의 응답 상태는 따로 정한다.
 *
 * <p>JDK 내장 {@code HttpServer}를 쓰는 것은 다른 외부 스텁과 같은 이유다: 실제 HTTP를 타야 RestClient 배선·인증 헤더·직렬화까지 함께
 * 검증된다. 단위 테스트와 통합 테스트가 함께 쓰므로 여기 둔다.
 *
 * <p>{@link #hold()}는 Langfuse가 멈춘 상황용이다. 닫을 때까지(최대 10초) 답을 미룬다.
 */
public final class LangfuseOtelStub implements AutoCloseable {

  public static final String TRACES_PATH = "/api/public/otel/v1/traces";

  public static final String DELETE_TRACES_PATH = "/api/public/traces";

  private final HttpServer server;
  private final ExecutorService handlers = Executors.newCachedThreadPool();
  private final List<Received> received = new CopyOnWriteArrayList<>();
  private final CountDownLatch release = new CountDownLatch(1);

  private volatile int status = 200;
  private volatile int deleteStatus = 200;
  private volatile boolean holding;

  private LangfuseOtelStub() {
    try {
      server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    server.createContext(TRACES_PATH, exchange -> handle(exchange, status));
    server.createContext(DELETE_TRACES_PATH, exchange -> handle(exchange, deleteStatus));
    server.setExecutor(handlers);
    server.start();
  }

  public static LangfuseOtelStub start() {
    return new LangfuseOtelStub();
  }

  /** 기록기 오리진 — 경로는 기록기가 붙인다. */
  public String baseUrl() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  /** 다음 전송 요청부터 이 상태로 답한다. */
  public void respondWith(int httpStatus) {
    status = httpStatus;
  }

  /** 다음 기록 지우기 요청부터 이 상태로 답한다. */
  public void respondToDeleteWith(int httpStatus) {
    deleteStatus = httpStatus;
  }

  /** 다음 요청부터 닫을 때까지 답하지 않는다. */
  public void hold() {
    holding = true;
  }

  /** 받은 요청 전부(받은 순서). 답을 미루는 중인 요청도 받은 것으로 센다. */
  public List<Received> received() {
    return List.copyOf(received);
  }

  /** 받은 전송 요청만(받은 순서). */
  public List<Received> traces() {
    return received.stream().filter(request -> TRACES_PATH.equals(request.path())).toList();
  }

  /** 받은 기록 지우기 요청만(받은 순서). */
  public List<Received> deletes() {
    return received.stream().filter(request -> DELETE_TRACES_PATH.equals(request.path())).toList();
  }

  @Override
  public void close() {
    release.countDown();
    server.stop(0);
    handlers.shutdownNow();
  }

  private void handle(HttpExchange exchange, int responseStatus) throws IOException {
    received.add(
        new Received(
            exchange.getRequestMethod(),
            exchange.getRequestURI().getPath(),
            exchange.getRequestHeaders().getFirst("Authorization"),
            exchange.getRequestHeaders().getFirst("Content-Type"),
            exchange.getRequestHeaders().getFirst("x-langfuse-ingestion-version"),
            new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
    if (holding) {
      try {
        release.await(10, TimeUnit.SECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    exchange.sendResponseHeaders(responseStatus, -1);
    exchange.close();
  }

  /** 받은 요청 하나 — 방식·경로·인증·본문 형식·수집 버전 헤더와 본문. */
  public record Received(
      String method,
      String path,
      String authorization,
      String contentType,
      String ingestionVersion,
      String body) {}
}
