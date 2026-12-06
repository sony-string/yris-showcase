package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.R2;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.chat.service.ChatSendService;
import com.yris.cowatch.chat.service.FloodConfigRefresher;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import tools.jackson.databind.JsonNode;

/**
 * 도배 방지 — 수락 판정 스크립트 · 거부 통지 · 설정 복사 · 거부 로그(SPEC-FDH-238-flood-api §4 케이스 1~11·14·15).
 *
 * <p>따로 적지 않으면 한도는 기본값이다.
 */
class ChatFloodIntegrationTest extends ChatIntegrationTestSupport {

  private static final String RATE_LIMITED = "chat-rate-limited";
  private static final String CONFIG_KEY = "cowatch:chat:flood-config";

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger sendLogger = (Logger) LoggerFactory.getLogger(ChatSendService.class);

  @BeforeEach
  void captureLogs() {
    logs.start();
    sendLogger.addAppender(logs);
  }

  @AfterEach
  void releaseLogs() {
    sendLogger.detachAppender(logs);
  }

  @Test
  @DisplayName("케이스 10 — 설정 행을 5초에 3개로 바꾸고 복사하면 모든 방에서 4번째를 거부한다")
  void appliesChangedConfig() throws Exception {
    floodLimit(5_000, 3);
    Client u1 = connect(U1).subscribeChat(R1);
    Client u2 = connect(U2).subscribeChat(R2);

    fill(u1, R1, 3);
    fill(u2, R2, 3);
    u1.sendText(R1, "fourth01", "네 번째");
    u2.sendText(R2, "fourth02", "네 번째");

    assertThat(u1.nextError().get("type").asString()).isEqualTo(RATE_LIMITED);
    assertThat(u2.nextError().get("type").asString()).isEqualTo(RATE_LIMITED);
  }

  @Test
  @DisplayName("케이스 14 — 수락·중복·검증 거부·Redis 장애에는 거부 로그를 남기지 않는다")
  void logsOnlyFloodRejections() throws Exception {
    Client u1 = connect(U1).subscribeChat(R1);
    u1.sendText(R1, "okay0001", "수락");
    u1.nextChat();
    u1.sendText(R1, "okay0001", "수락");
    u1.nextChat();
    u1.sendText(R1, "empty001", " ");
    assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-empty");

    TestcontainersConfiguration.pauseRedis();
    try {
      u1.sendText(R1, "down0001", "장애");
      assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-unavailable");
    } finally {
      TestcontainersConfiguration.unpauseRedis();
    }

    assertThat(rejectionLogs()).isEmpty();
  }

  @Test
  @DisplayName("케이스 19 — RDS가 응답하지 않으면 5초 남짓에 WARN으로 끝나고 설정 키는 그대로, 풀린 뒤 복사는 정상")
  void givesUpOnUnresponsiveRds() throws Exception {
    floodLimit(5_000, 3);
    ListAppender<ILoggingEvent> refresherLogs = new ListAppender<>();
    Logger refresherLogger = (Logger) LoggerFactory.getLogger(FloodConfigRefresher.class);
    refresherLogs.start();
    refresherLogger.addAppender(refresherLogs);
    try (Connection locker = jdbc.getDataSource().getConnection()) {
      // 다른 트랜잭션이 테이블을 잡고 있으면 읽기가 서버 응답 없이 기다린다
      locker.setAutoCommit(false);
      try (Statement lock = locker.createStatement()) {
        lock.execute("LOCK TABLE chat_flood_config IN ACCESS EXCLUSIVE MODE");
      }
      try {
        long started = System.nanoTime();
        // 제한 시간이 듣지 않으면 잠금이 풀릴 때까지 끝나지 않으므로, 테스트가 멈추지 않게 따로 기다린다
        CompletableFuture.runAsync(floodConfigRefresher::refresh).get(15, TimeUnit.SECONDS);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
            .isBetween(4_500L, 10_000L);
      } finally {
        locker.rollback();
      }
    } finally {
      refresherLogger.detachAppender(refresherLogs);
    }

    assertThat(refresherLogs.list)
        .anyMatch(
            e ->
                e.getLevel() == Level.WARN
                    && e.getFormattedMessage().contains("chat flood config refresh failed"));
    assertThat(redis.<String, String>opsForHash().entries(CONFIG_KEY))
        .containsEntry("windowMs", "5000")
        .containsEntry("maxCount", "3");

    jdbc.update("UPDATE chat_flood_config SET window_ms = 8000, max_count = 4 WHERE id = 1");
    floodConfigRefresher.refresh();

    assertThat(redis.<String, String>opsForHash().entries(CONFIG_KEY))
        .containsEntry("windowMs", "8000")
        .containsEntry("maxCount", "4");
  }

  /** 보내기만 한다. requestId는 {@code prefix} + 번호다. */
  private static void sendMany(Client client, String roomId, String prefix, int count) {
    for (int n = 0; n < count; n++) {
      client.sendText(roomId, String.format("%s%06d", prefix, n), prefix + " " + n);
    }
  }

  /** {@code count}개를 보내고 모두 방송될 때까지 기다린다 — 보낸 연결이 그 방을 구독하고 있어야 한다. 수락된 messageId를 돌려준다. */
  private List<String> fill(Client client, String roomId, int count) throws InterruptedException {
    String prefix = "f" + UUID.randomUUID().toString().substring(0, 4);
    sendMany(client, roomId, prefix, count);
    return receive(client, count).stream().map(e -> e.get("i").asString()).toList();
  }

  private static List<JsonNode> receive(Client client, int count) throws InterruptedException {
    List<JsonNode> elements = new ArrayList<>();
    for (int n = 0; n < count; n++) {
      JsonNode element = client.nextChat();
      assertThat(element).as("chat element " + n).isNotNull();
      elements.add(element);
    }
    return elements;
  }

  private List<ILoggingEvent> rejectionLogs() {
    return logs.list.stream()
        .filter(e -> "chat.flood.rejected".equals(keyValues(e).get("event")))
        .toList();
  }

  private static Map<String, String> keyValues(ILoggingEvent event) {
    List<KeyValuePair> pairs =
        event.getKeyValuePairs() == null ? List.of() : event.getKeyValuePairs();
    return pairs.stream().collect(Collectors.toMap(p -> p.key, p -> String.valueOf(p.value)));
  }
}
