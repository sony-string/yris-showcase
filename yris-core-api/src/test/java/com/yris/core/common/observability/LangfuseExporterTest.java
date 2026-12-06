package com.yris.core.common.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.jayway.jsonpath.JsonPath;
import com.yris.core.testsupport.CapturedLogs;
import com.yris.core.testsupport.LangfuseOtelStub;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.RestClient;

/**
 * Langfuse 기록기 — 꺼짐·키 없음, OTLP 본문과 헤더 모양, 실패해도 예외·대기 없음, 로그에 키가 없는지.
 *
 * <p>Langfuse는 {@link LangfuseOtelStub}이 받는다. 실제 HTTP를 타므로 인증 헤더·직렬화까지 함께 본다. 실행기는 대부분 호출 스레드에서 바로
 * 도는 것으로 갈아 끼워 순서를 고정하고, 기다리지 않는지 보는 케이스만 진짜 스레드를 쓴다.
 */
class LangfuseExporterTest {

  private static final String PUBLIC_KEY = "pk-lf-test-public-0123";
  private static final String SECRET_KEY = "sk-lf-test-secret-4567";
  private static final Instant START = Instant.parse("2026-10-18T05:00:00.123456789Z");
  private static final Instant END = Instant.parse("2026-10-18T05:00:00.523456789Z");

  private final LangfuseOtelStub langfuse = LangfuseOtelStub.start();

  @AfterEach
  void stopStub() {
    langfuse.close();
  }

  @Nested
  @DisplayName("꺼짐·키 없음")
  class Inactive {

    @Test
    @DisplayName("꺼져 있으면 클라이언트를 만들지 않고 기록을 조립하지도 않는다")
    void disabledNeverBuildsOrSends() {
      AtomicInteger built = new AtomicInteger();
      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        LangfuseExporter exporter =
            new LangfuseExporter(
                new LangfuseProperties(false, langfuse.baseUrl(), PUBLIC_KEY, SECRET_KEY, null),
                Runnable::run,
                never());

        exporter.export(LangfuseExporter.newTraceId(), counting(built));

        assertThat(exporter.active()).isFalse();
        assertThat(built).hasValue(0);
        // 운영 기본값이 꺼짐이라 매 기동마다 경고가 찍히면 소음이다.
        assertThat(logs.warnings()).isEmpty();
      }
      assertThat(langfuse.received()).isEmpty();
    }

    @ParameterizedTest(name = "[{index}] public=\"{0}\" secret=\"{1}\"")
    @CsvSource({"'',''", "'',sk-lf-x", "pk-lf-x,''", "'   ',sk-lf-x"})
    @DisplayName("켜져 있어도 키 둘 중 하나가 비면 꺼진 채로 뜨고 WARN 한 줄만 남긴다")
    void enabledWithoutKeysStaysOff(String publicKey, String secretKey) {
      AtomicInteger built = new AtomicInteger();
      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        LangfuseExporter exporter =
            new LangfuseExporter(
                new LangfuseProperties(true, langfuse.baseUrl(), publicKey, secretKey, null),
                Runnable::run,
                never());

        exporter.export(LangfuseExporter.newTraceId(), counting(built));

        assertThat(exporter.active()).isFalse();
        assertThat(built).hasValue(0);
        assertThat(logs.warnings()).singleElement().asString().contains("LANGFUSE_PUBLIC_KEY");
      }
      assertThat(langfuse.received()).isEmpty();
    }

    @Test
    @DisplayName("빈 설정은 꺼짐·팀 리전·5초에서 출발하고, 설정 문자열에 키가 찍히지 않는다")
    void defaultsAndMaskedToString() {
      LangfuseProperties empty = new LangfuseProperties(false, null, null, null, null);
      LangfuseProperties keyed = new LangfuseProperties(true, null, PUBLIC_KEY, SECRET_KEY, null);

      assertThat(empty.baseUrl()).isEqualTo("https://jp.cloud.langfuse.com");
      assertThat(empty.timeout()).isEqualTo(Duration.ofSeconds(5));
      assertThat(empty.hasKeys()).isFalse();
      assertThat(keyed.toString()).doesNotContain(PUBLIC_KEY).doesNotContain(SECRET_KEY);
    }
  }

  @Nested
  @DisplayName("보내는 모양")
  class Shape {

    @Test
    @DisplayName("OTel 경로로 Basic 인증·수집 버전 4·JSON 본문을 보낸다")
    void postsToOtelEndpointWithBasicAuth() {
      activeExporter()
          .export(
              LangfuseExporter.newTraceId(),
              () -> generation(LangfuseGeneration.Level.DEFAULT, null));

      LangfuseOtelStub.Received request = langfuse.received().getFirst();
      assertThat(langfuse.received()).hasSize(1);
      assertThat(request.method()).isEqualTo("POST");
      assertThat(request.path()).isEqualTo("/api/public/otel/v1/traces");
      assertThat(request.authorization()).isEqualTo("Basic " + basic(PUBLIC_KEY, SECRET_KEY));
      assertThat(request.ingestionVersion()).isEqualTo("4");
      assertThat(request.contentType()).startsWith("application/json");
    }

    @Test
    @DisplayName("리소스·계측 범위·span이 하나씩이고 ID는 16진, 시각은 나노초 문자열이다")
    void oneSpanPerRequest() {
      activeExporter()
          .export(
              LangfuseExporter.newTraceId(),
              () -> generation(LangfuseGeneration.Level.DEFAULT, null));

      String body = langfuse.received().getFirst().body();
      assertThat((List<?>) JsonPath.read(body, "$.resourceSpans")).hasSize(1);
      assertThat((List<?>) JsonPath.read(body, "$.resourceSpans[0].scopeSpans")).hasSize(1);
      assertThat((List<?>) JsonPath.read(body, "$.resourceSpans[0].scopeSpans[0].spans"))
          .hasSize(1);
      assertThat((String) JsonPath.read(body, "$.resourceSpans[0].resource.attributes[0].key"))
          .isEqualTo("service.name");
      assertThat(
              (String)
                  JsonPath.read(
                      body, "$.resourceSpans[0].resource.attributes[0].value.stringValue"))
          .isEqualTo("yris-core-api");
      assertThat((String) JsonPath.read(body, span("traceId"))).matches("[0-9a-f]{32}");
      assertThat((String) JsonPath.read(body, span("spanId"))).matches("[0-9a-f]{16}");
      assertThat((String) JsonPath.read(body, span("name"))).isEqualTo("nickname-ai:judge");
      assertThat((Integer) JsonPath.read(body, span("kind"))).isEqualTo(1);
      assertThat((String) JsonPath.read(body, span("startTimeUnixNano")))
          .isEqualTo("1792299600123456789");
      assertThat((String) JsonPath.read(body, span("endTimeUnixNano")))
          .isEqualTo("1792299600523456789");
      assertThat(body).doesNotContain("\"status\"");
    }

    @Test
    @DisplayName("트레이스·관측 속성은 SDK v4 이름이고, 문자열이 아닌 값은 JSON 문자열로 싣는다")
    void attributesFollowSdkNames() {
      activeExporter()
          .export(
              LangfuseExporter.newTraceId(),
              () -> generation(LangfuseGeneration.Level.DEFAULT, null));

      Map<String, String> attributes = attributesOf(langfuse.received().getFirst().body());
      assertThat(attributes)
          .containsEntry("langfuse.trace.name", "nickname-ai-check")
          .containsEntry("user.id", "7d0f5d8e-3c1a-4b2e-9f6a-1b2c3d4e5f60")
          .containsEntry("langfuse.observation.type", "generation")
          .containsEntry("langfuse.observation.model.name", "gpt-6-luna")
          .containsEntry("langfuse.observation.input", "{\"input\":\"아리스\"}")
          .containsEntry("langfuse.observation.output", "{\"verdict\":\"passed\"}")
          .containsEntry(
              "langfuse.observation.usage_details", "{\"input\":120,\"output\":3,\"total\":123}")
          .containsEntry("langfuse.observation.level", "DEFAULT")
          .containsEntry("langfuse.observation.metadata.verdict", "passed")
          .containsEntry("langfuse.observation.metadata.threshold", "0.7")
          .containsEntry("langfuse.observation.metadata.timeoutMs", "3000")
          .doesNotContainKey("langfuse.observation.status_message");
    }

    @Test
    @DisplayName("ERROR면 span 상태도 오류이고, 빈 값(userId·토큰·메타의 null)은 싣지 않는다")
    void errorAndEmptyValues() {
      Map<String, Object> metadata = new LinkedHashMap<>();
      metadata.put("verdict", "unavailable");
      metadata.put("cause", null);
      activeExporter()
          .export(
              LangfuseExporter.newTraceId(),
              () ->
                  new LangfuseGeneration(
                      "nickname-ai-check",
                      "nickname-ai:judge",
                      null,
                      "gpt-6-luna",
                      Map.of("input", "아리스"),
                      null,
                      new LangfuseGeneration.Usage(null, null, null),
                      START,
                      END,
                      LangfuseGeneration.Level.ERROR,
                      "timeout",
                      metadata));

      String body = langfuse.received().getFirst().body();
      assertThat((Integer) JsonPath.read(body, span("status.code"))).isEqualTo(2);
      assertThat((String) JsonPath.read(body, span("status.message"))).isEqualTo("timeout");
      assertThat(attributesOf(body))
          .containsEntry("langfuse.observation.level", "ERROR")
          .containsEntry("langfuse.observation.status_message", "timeout")
          .containsEntry("langfuse.observation.metadata.verdict", "unavailable")
          .doesNotContainKeys(
              "user.id",
              "langfuse.observation.output",
              "langfuse.observation.usage_details",
              "langfuse.observation.metadata.cause");
    }

    @Test
    @DisplayName("기록마다 요청 하나·트레이스 ID 하나다")
    void eachExportIsItsOwnTrace() {
      LangfuseExporter exporter = activeExporter();

      exporter.export(
          LangfuseExporter.newTraceId(), () -> generation(LangfuseGeneration.Level.DEFAULT, null));
      exporter.export(
          LangfuseExporter.newTraceId(), () -> generation(LangfuseGeneration.Level.DEFAULT, null));

      List<LangfuseOtelStub.Received> received = langfuse.received();
      assertThat(received).hasSize(2);
      assertThat((String) JsonPath.read(received.get(0).body(), span("traceId")))
          .isNotEqualTo(JsonPath.read(received.get(1).body(), span("traceId")));
    }
  }

  @Nested
  @DisplayName("실패해도 흐름을 막지 않는다")
  class Failures {

    @Test
    @DisplayName("5xx면 예외 없이 WARN 한 줄에 상태 코드만 남긴다")
    void serverErrorIsSwallowed() {
      langfuse.respondWith(503);

      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        activeExporter()
            .export(
                LangfuseExporter.newTraceId(),
                () -> generation(LangfuseGeneration.Level.DEFAULT, null));

        assertThat(logs.warnings())
            .singleElement()
            .asString()
            .contains("langfuse.export.failed", "cause=http-503");
        assertNoSecrets(logs);
      }
    }

    @Test
    @DisplayName("401이어도 오류 본문을 로그에 옮기지 않는다")
    void unauthorizedIsSwallowed() {
      langfuse.respondWith(401);

      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        activeExporter()
            .export(
                LangfuseExporter.newTraceId(),
                () -> generation(LangfuseGeneration.Level.DEFAULT, null));

        assertThat(logs.warnings()).singleElement().asString().contains("cause=http-401");
        assertNoSecrets(logs);
      }
    }

    @Test
    @DisplayName("연결이 안 되면 network로 남긴다")
    void connectionFailureIsSwallowed() throws IOException {
      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        new LangfuseExporter(
                new LangfuseProperties(true, closedPortUrl(), PUBLIC_KEY, SECRET_KEY, null),
                Runnable::run)
            .export(
                LangfuseExporter.newTraceId(),
                () -> generation(LangfuseGeneration.Level.DEFAULT, null));

        assertThat(logs.warnings()).singleElement().asString().contains("cause=network");
        assertNoSecrets(logs);
      }
    }

    @Test
    @DisplayName("제한 시간 안에 답이 없으면 timeout으로 남긴다")
    void timeoutIsSwallowed() {
      langfuse.hold();

      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        new LangfuseExporter(
                new LangfuseProperties(
                    true, langfuse.baseUrl(), PUBLIC_KEY, SECRET_KEY, Duration.ofMillis(300)),
                Runnable::run)
            .export(
                LangfuseExporter.newTraceId(),
                () -> generation(LangfuseGeneration.Level.DEFAULT, null));

        assertThat(logs.warnings()).singleElement().asString().contains("cause=timeout");
      }
    }

    @Test
    @DisplayName("대기열이 차서 거절되면 rejected로 남기고 예외를 내지 않는다")
    void rejectionIsSwallowed() {
      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        new LangfuseExporter(
                new LangfuseProperties(true, langfuse.baseUrl(), PUBLIC_KEY, SECRET_KEY, null),
                task -> {
                  throw new RejectedExecutionException("queue full");
                })
            .export(
                LangfuseExporter.newTraceId(),
                () -> generation(LangfuseGeneration.Level.DEFAULT, null));

        assertThat(logs.warnings()).singleElement().asString().contains("cause=rejected");
      }
      assertThat(langfuse.received()).isEmpty();
    }

    @Test
    @DisplayName("기록 조립이 깨져도 build로 남기고 예외를 내지 않는다")
    void brokenGenerationIsSwallowed() {
      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        activeExporter()
            .export(
                LangfuseExporter.newTraceId(),
                () -> {
                  throw new IllegalStateException("broken");
                });

        assertThat(logs.warnings()).singleElement().asString().contains("cause=build");
      }
      assertThat(langfuse.received()).isEmpty();
    }

    @Test
    @DisplayName("Langfuse가 멈춰 있어도 export는 기다리지 않고 바로 돌아온다")
    void exportNeverWaits() throws InterruptedException {
      langfuse.hold();
      ExecutorService exportThread = Executors.newSingleThreadExecutor();
      try {
        LangfuseExporter exporter =
            new LangfuseExporter(
                new LangfuseProperties(true, langfuse.baseUrl(), PUBLIC_KEY, SECRET_KEY, null),
                exportThread);

        long started = System.nanoTime();
        exporter.export(
            LangfuseExporter.newTraceId(),
            () -> generation(LangfuseGeneration.Level.DEFAULT, null));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(elapsed).isLessThan(Duration.ofMillis(200));
        // 정말로 보내러 갔는지 — 안 보냈다면 위 단언은 아무것도 재지 않은 것이다.
        await().atMost(Duration.ofSeconds(3)).until(() -> langfuse.received().size() == 1);
      } finally {
        // 멈춘 전송을 끊으면 전송 스레드가 network WARN을 남긴다. 그 줄이 이 테스트 안에서 찍힌 뒤에 끝낸다 —
        // 늦게 찍히면 다음 테스트가 붙인 로그 수집기에 섞여 그 테스트의 「WARN 한 줄」 단언을 깬다.
        exportThread.shutdownNow();
        assertThat(exportThread.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
      }
    }

    @Test
    @DisplayName("켜질 때 남기는 로그에 키가 없다")
    void startupLogOmitsKeys() {
      try (CapturedLogs logs = CapturedLogs.of(LangfuseExporter.class)) {
        activeExporter();

        assertThat(logs.infos()).singleElement().asString().contains("켜짐");
        assertNoSecrets(logs);
      }
    }
  }

  @Nested
  @DisplayName("트레이스 ID")
  class TraceIds {

    @Test
    @DisplayName("부르는 쪽이 준 트레이스 ID를 그대로 싣는다 — 장부에 먼저 적은 값과 같아야 지울 수 있다")
    void sendsGivenTraceId() {
      String traceId = LangfuseExporter.newTraceId();

      activeExporter().export(traceId, () -> generation(LangfuseGeneration.Level.DEFAULT, null));

      assertThat((String) JsonPath.read(langfuse.received().getFirst().body(), span("traceId")))
          .isEqualTo(traceId);
    }

    @Test
    @DisplayName("새 트레이스 ID는 소문자 16진 32자리이고 뽑을 때마다 다르다")
    void newTraceIdIsLowercaseHex() {
      String first = LangfuseExporter.newTraceId();
      String second = LangfuseExporter.newTraceId();

      assertThat(first).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
      assertThat(second).matches("[0-9a-f]{32}").isNotEqualTo(first);
    }
  }

  @Nested
  @DisplayName("기록 지우기")
  class DeleteTraces {

    @Test
    @DisplayName("DELETE /api/public/traces에 Basic 인증과 traceIds 본문을 보내고, 2xx면 성공이다")
    void deletesWithBody() {
      List<String> traceIds = List.of(LangfuseExporter.newTraceId(), LangfuseExporter.newTraceId());

      LangfuseExporter.TraceDeletion deletion = activeExporter().deleteTraces(traceIds);

      assertThat(deletion.succeeded()).isTrue();
      assertThat(deletion.cause()).isNull();
      LangfuseOtelStub.Received request = langfuse.deletes().getFirst();
      assertThat(request.method()).isEqualTo("DELETE");
      assertThat(request.path()).isEqualTo(LangfuseOtelStub.DELETE_TRACES_PATH);
      assertThat(request.authorization()).isEqualTo("Basic " + basic(PUBLIC_KEY, SECRET_KEY));
      assertThat(request.contentType()).startsWith("application/json");
      List<String> sent = JsonPath.read(request.body(), "$.traceIds");
      assertThat(sent).containsExactlyElementsOf(traceIds);
      assertThat(langfuse.traces()).isEmpty();
    }

    @Test
    @DisplayName("2xx가 아니면 실패이고 원인은 상태 코드다 — 예외를 내지 않는다")
    void failsOnNon2xx() {
      langfuse.respondToDeleteWith(429);

      LangfuseExporter.TraceDeletion deletion =
          activeExporter().deleteTraces(List.of(LangfuseExporter.newTraceId()));

      assertThat(deletion.succeeded()).isFalse();
      assertThat(deletion.cause()).isEqualTo("http-429");
    }

    @Test
    @DisplayName("연결이 안 되면 network, 제한 시간 안에 답이 없으면 timeout이다")
    void failsOnNetworkAndTimeout() throws IOException {
      LangfuseExporter unreachable =
          new LangfuseExporter(
              new LangfuseProperties(true, closedPortUrl(), PUBLIC_KEY, SECRET_KEY, null),
              Runnable::run);
      assertThat(unreachable.deleteTraces(List.of(LangfuseExporter.newTraceId())).cause())
          .isEqualTo("network");

      langfuse.hold();
      LangfuseExporter slow =
          new LangfuseExporter(
              new LangfuseProperties(
                  true, langfuse.baseUrl(), PUBLIC_KEY, SECRET_KEY, Duration.ofMillis(300)),
              Runnable::run);
      assertThat(slow.deleteTraces(List.of(LangfuseExporter.newTraceId())).cause())
          .isEqualTo("timeout");
    }

    @Test
    @DisplayName("꺼져 있으면 보내지 않고 실패(inactive)다")
    void inactiveNeverSends() {
      LangfuseExporter disabled =
          new LangfuseExporter(
              new LangfuseProperties(false, langfuse.baseUrl(), PUBLIC_KEY, SECRET_KEY, null),
              Runnable::run,
              never());

      assertThat(disabled.deleteTraces(List.of(LangfuseExporter.newTraceId())).cause())
          .isEqualTo("inactive");
      assertThat(langfuse.received()).isEmpty();
    }
  }

  private LangfuseExporter activeExporter() {
    return new LangfuseExporter(
        new LangfuseProperties(true, langfuse.baseUrl(), PUBLIC_KEY, SECRET_KEY, null),
        Runnable::run);
  }

  private static LangfuseGeneration generation(LangfuseGeneration.Level level, String status) {
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("verdict", "passed");
    metadata.put("threshold", 0.7);
    metadata.put("timeoutMs", 3000L);
    return new LangfuseGeneration(
        "nickname-ai-check",
        "nickname-ai:judge",
        "7d0f5d8e-3c1a-4b2e-9f6a-1b2c3d4e5f60",
        "gpt-6-luna",
        Map.of("input", "아리스"),
        Map.of("verdict", "passed"),
        new LangfuseGeneration.Usage(120L, 3L, 123L),
        START,
        END,
        level,
        status,
        metadata);
  }

  /** span 속성 목록을 이름 → 문자열 값으로 편다. */
  private static Map<String, String> attributesOf(String body) {
    List<Map<String, Object>> attributes = JsonPath.read(body, span("attributes"));
    Map<String, String> flat = new LinkedHashMap<>();
    for (Map<String, Object> attribute : attributes) {
      @SuppressWarnings("unchecked")
      Map<String, Object> value = (Map<String, Object>) attribute.get("value");
      flat.put((String) attribute.get("key"), (String) value.get("stringValue"));
    }
    return flat;
  }

  private static String span(String path) {
    return "$.resourceSpans[0].scopeSpans[0].spans[0]." + path;
  }

  private static String basic(String publicKey, String secretKey) {
    return Base64.getEncoder()
        .encodeToString((publicKey + ":" + secretKey).getBytes(StandardCharsets.UTF_8));
  }

  /** 열었다 닫은 포트 — 연결이 거절된다. */
  private static String closedPortUrl() throws IOException {
    try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      return "http://127.0.0.1:" + socket.getLocalPort();
    }
  }

  private static void assertNoSecrets(CapturedLogs logs) {
    List<String> messages =
        Stream.of(logs.infos(), logs.warnings(), logs.errors()).flatMap(List::stream).toList();
    assertThat(messages)
        .noneMatch(message -> message.contains(SECRET_KEY))
        .noneMatch(message -> message.contains(PUBLIC_KEY))
        .noneMatch(message -> message.contains(basic(PUBLIC_KEY, SECRET_KEY)));
  }

  private static Supplier<LangfuseGeneration> counting(AtomicInteger built) {
    return () -> {
      built.incrementAndGet();
      return generation(LangfuseGeneration.Level.DEFAULT, null);
    };
  }

  /** 빌더를 꺼내면 실패한다 — 꺼진 기록기가 클라이언트를 만들지조차 않는다는 증거다. */
  private static Supplier<RestClient.Builder> never() {
    return () -> {
      throw new AssertionError("꺼진 기록기가 HTTP 클라이언트를 만들었다");
    };
  }
}
