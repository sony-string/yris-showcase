package com.yris.cowatch.common.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import com.yris.cowatch.common.profile.CoreProfileClient.CoreProfileUnavailableException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** core 내부 프로필 호출 — 제한 시간·재시도 조건·호출 한 번의 300ms 예산. */
class CoreProfileClientTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID OTHER = UUID.fromString("00000000-0000-7000-8000-00000000000a");
  private static final String BODY =
      "{\"items\":[{\"userId\":\"" + USER + "\",\"nickname\":\"민우\",\"nicknameCode\":\"001233\"}]}";

  @Nested
  @DisplayName("실제 HTTP")
  class OverHttp {

    private HttpServer server;
    private final AtomicLong delayMs = new AtomicLong();
    private final AtomicInteger status = new AtomicInteger(200);
    private final List<URI> requested = new ArrayList<>();

    @BeforeEach
    void startServer() throws IOException {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.setExecutor(Executors.newCachedThreadPool());
      server.createContext(
          "/",
          exchange -> {
            synchronized (requested) {
              requested.add(exchange.getRequestURI());
            }
            try {
              Thread.sleep(delayMs.get());
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
            byte[] body = BODY.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
              out.write(body);
            } catch (IOException ignored) {
              // 클라이언트가 제한 시간에서 끊고 간 경우다.
            }
          });
      server.start();
    }

    @AfterEach
    void stopServer() {
      server.stop(0);
    }

    private CoreProfileClient client() {
      return new CoreProfileClient("http://127.0.0.1:" + server.getAddress().getPort() + "/", JSON);
    }

    @Test
    @DisplayName("내부 경로에 사용자 ID를 쉼표로 이어 묻고 응답의 닉네임·코드를 옮긴다")
    void fetchesProfiles() {
      Map<UUID, com.yris.cowatch.common.profile.DisplayName> names =
          client().fetch(List.of(USER, OTHER));

      assertThat(names)
          .containsExactly(
              Map.entry(
                  USER, new com.yris.cowatch.common.profile.DisplayName(USER, "민우", "001233")));
      assertThat(requested)
          .singleElement()
          .satisfies(
              uri -> {
                assertThat(uri.getPath()).isEqualTo("/v1/internal/users/profiles");
                assertThat(uri.getQuery()).isEqualTo("ids=" + USER + "," + OTHER);
              });
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(ints = {500, 202})
    @DisplayName("core가 200이 아닌 상태로 답하면 본문이 있어도 실패로 친다")
    void failsOnNon200(int code) {
      status.set(code);

      assertThatThrownBy(() -> client().fetch(List.of(USER)))
          .isInstanceOf(CoreProfileUnavailableException.class);
    }

    @Test
    @DisplayName("응답이 250ms 늦으면 읽기 제한 시간에서 끊어 시간 초과로 실패하고 300ms 안에 돌아온다")
    void timesOutWithinBudget() {
      CoreProfileClient client = client();
      client.fetch(List.of(USER));
      delayMs.set(250);

      long started = System.nanoTime();
      assertThatThrownBy(() -> client.fetch(List.of(USER)))
          .isInstanceOfSatisfying(
              CoreProfileUnavailableException.class, e -> assertThat(e.timedOut()).isTrue());

      assertThat(Duration.ofNanos(System.nanoTime() - started))
          .isLessThanOrEqualTo(CoreProfileClient.CALL_BUDGET);
      assertThat(requested).hasSize(2);
    }
  }

  @Nested
  @DisplayName("재시도")
  class Retry {

    @Test
    @DisplayName("첫 연결이 즉시 거부되면 한 번 더 시도해 닉네임을 받는다")
    void retriesRefusedConnection() {
      ScriptedTransport transport = new ScriptedTransport(new ConnectException("refused"), null);

      Map<UUID, com.yris.cowatch.common.profile.DisplayName> names =
          new CoreProfileClient("http://core", transport, JSON).fetch(List.of(USER));

      assertThat(names).containsKey(USER);
      assertThat(transport.timeouts).hasSize(2);
    }

    @Test
    @DisplayName("거부 뒤 재시도도 늦으면 실패하고, 재시도 제한 시간은 첫 시도에 쓴 만큼 줄어 두 시도 합이 300ms를 넘지 않는다")
    void retryUsesRemainingBudget() {
      ScriptedTransport transport =
          new ScriptedTransport(new ConnectException("refused"), new HttpTimeoutException("slow"));
      transport.firstAttemptMs = 150;

      assertThatThrownBy(
              () -> new CoreProfileClient("http://core", transport, JSON).fetch(List.of(USER)))
          .isInstanceOfSatisfying(
              CoreProfileUnavailableException.class, e -> assertThat(e.timedOut()).isTrue());

      assertThat(transport.timeouts).hasSize(2);
      assertThat(transport.timeouts.get(0)).isEqualTo(CoreProfileClient.READ_TIMEOUT);
      assertThat(Duration.ofMillis(transport.firstAttemptMs).plus(transport.timeouts.get(1)))
          .isLessThanOrEqualTo(CoreProfileClient.CALL_BUDGET);
    }

    @Test
    @DisplayName("시간 초과는 재시도하지 않는다")
    void doesNotRetryTimeout() {
      ScriptedTransport transport = new ScriptedTransport(new HttpTimeoutException("slow"), null);

      assertThatThrownBy(
              () -> new CoreProfileClient("http://core", transport, JSON).fetch(List.of(USER)))
          .isInstanceOf(CoreProfileUnavailableException.class);

      assertThat(transport.timeouts).hasSize(1);
    }
  }

  /** 시도마다 정해 둔 실패를 던지고(null이면 정상 응답), 받은 제한 시간을 적는다. */
  private static final class ScriptedTransport implements CoreProfileClient.Transport {

    private final IOException[] script;
    private final List<Duration> timeouts = new ArrayList<>();
    private long firstAttemptMs;

    ScriptedTransport(IOException... script) {
      this.script = script;
    }

    @Override
    public String get(URI uri, Duration timeout) throws IOException, InterruptedException {
      int attempt = timeouts.size();
      timeouts.add(timeout);
      if (attempt == 0 && firstAttemptMs > 0) {
        Thread.sleep(firstAttemptMs);
      }
      IOException failure = attempt < script.length ? script[attempt] : null;
      if (failure != null) {
        throw failure;
      }
      return BODY;
    }
  }
}
