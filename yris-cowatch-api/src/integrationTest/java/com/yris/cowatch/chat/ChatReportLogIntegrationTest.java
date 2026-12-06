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
import com.yris.cowatch.chat.service.ChatReportService;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import tools.jackson.databind.JsonNode;

/** 신고 로그 — 케이스 34·35와 장애 케이스 36·37·39의 로그. */
class ChatReportLogIntegrationTest extends ChatReportIntegrationTestSupport {

  private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
  private final Logger reportLogger = (Logger) LoggerFactory.getLogger(ChatReportService.class);

  @BeforeEach
  void captureLogs() {
    logs.start();
    reportLogger.addAppender(logs);
  }

  @AfterEach
  void releaseLogs() {
    reportLogger.detachAppender(logs);
  }

  @Test
  @DisplayName("케이스 34 — 접수는 INFO 한 줄에 본문·사유·두 UID를 싣고 IP는 없다")
  void logsAcceptance() throws Exception {
    String m1 = seedMessage(R1, U2, "스포 있음");

    outcomeOf(report(U1, R1, m1, "{\"reason\":\"OTHER\",\"reasonText\":\"직접 입력\"}"));

    assertThat(reportLogs())
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.getLevel()).isEqualTo(Level.INFO);
              assertThat(event.getFormattedMessage()).isEqualTo("chat report");
              assertThat(keyValues(event))
                  .containsExactlyInAnyOrderEntriesOf(
                      Map.of(
                          "event", "chat.report",
                          "outcome", "accepted",
                          "roomId", R1,
                          "messageId", m1,
                          "messageText", "스포 있음",
                          "reportedUserId", U2,
                          "reason", "OTHER",
                          "reasonText", "직접 입력",
                          "reporterUserId", U1));
            });
  }

  @Test
  @DisplayName("케이스 34 — 기타가 아닌 사유의 접수 로그는 직접 입력이 null이다")
  void logsNullReasonText() throws Exception {
    outcomeOf(report(U1, R1, seedMessage(R1, U2, "본문"), reason("SPOILER")));

    assertThat(keyValues(reportLogs().getFirst()))
        .containsEntry("reasonText", null)
        .containsEntry("reason", "SPOILER");
  }

  @Test
  @DisplayName("케이스 35 — 거부·중복 무시·한도 초과는 처리 구분·신고자·방만 싣는다")
  void logsOtherOutcomes() throws Exception {
    String m1 = seedMessage(R1, U2, "본문");
    outcomeOf(report(U1, R2, seedMessage(R2, U2, "R2 본문"), reason("ABUSE")));
    outcomeOf(report(U1, R1, m1, reason("SPOILER")));
    outcomeOf(report(U1, R1, m1, reason("ABUSE")));
    db.update("UPDATE chat_report_limit SET max_count = 1 WHERE id = 1");
    outcomeOf(report(U1, R1, seedMessage(R1, U2, "둘째"), reason("ABUSE")));

    List<ILoggingEvent> events = reportLogs();
    assertThat(events).hasSize(4);
    assertThat(keyValues(events.get(0)))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "event", "chat.report",
                "outcome", "rejected",
                "rejectReason", "not-a-member",
                "roomId", R2,
                "reporterUserId", U1));
    assertThat(keyValues(events.get(2)))
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "event",
                "chat.report",
                "outcome",
                "duplicate",
                "roomId",
                R1,
                "reporterUserId",
                U1));
    assertThat(keyValues(events.get(3))).containsEntry("outcome", "rate-limited");
    for (ILoggingEvent event : List.of(events.get(0), events.get(2), events.get(3))) {
      assertThat(event.getLevel()).isEqualTo(Level.INFO);
      assertThat(keyValues(event)).doesNotContainKeys("messageId", "messageText");
    }
  }

  @Test
  @DisplayName("케이스 36 — 토큰이 없으면 신고 로그를 쓰지 않는다")
  void doesNotLogUnauthenticated() throws Exception {
    assertThat(report(null, R1, seedMessage(R1, U2, "본문"), reason("ABUSE")).statusCode())
        .isEqualTo(401);

    assertThat(logs.list).isEmpty();
  }

  @Test
  @DisplayName("케이스 37 — 채팅 저장소가 응답하지 않으면 503, ERROR 한 줄, 신고 로그·행 없음")
  void failsWhenDynamoDbHangs() throws Exception {
    String m1 = seedMessage(R1, U2, "본문");
    HttpResponse<String> response;
    TestcontainersConfiguration.pauseDynamoDb();
    try {
      response = report(U1, R1, m1, reason("SPOILER"));
    } finally {
      TestcontainersConfiguration.unpauseDynamoDb();
    }

    assertUnavailable(response);
  }

  @Test
  @DisplayName("케이스 39 — 설정 행이 없으면 503, ERROR 한 줄, 신고 로그·행 없음")
  void failsWithoutLimitRow() throws Exception {
    db.update("DELETE FROM chat_report_limit");

    assertUnavailable(report(U1, R1, seedMessage(R1, U2, "본문"), reason("SPOILER")));
  }

  private void assertUnavailable(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(503);
    JsonNode problem = JSON.readTree(response.body());
    assertThat(problem.get("type").asString()).isEqualTo("chat-unavailable");
    assertThat(problem.get("detail")).isNull();
    assertThat(response.headers().firstValue(OUTCOME)).isEmpty();
    assertThat(logs.list)
        .singleElement()
        .extracting(ILoggingEvent::getLevel)
        .isEqualTo(Level.ERROR);
    assertThat(rowCount()).isZero();
  }

  private List<ILoggingEvent> reportLogs() {
    return logs.list.stream()
        .filter(event -> "chat.report".equals(keyValues(event).get("event")))
        .toList();
  }

  private static Map<String, Object> keyValues(ILoggingEvent event) {
    Map<String, Object> values = new HashMap<>();
    List<KeyValuePair> pairs = event.getKeyValuePairs();
    if (pairs != null) {
      pairs.forEach(pair -> values.put(pair.key, pair.value));
    }
    return values;
  }
}
