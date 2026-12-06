package com.yris.cowatch.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.testsupport.TestTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * 신고 통합 테스트 공통 — 채팅 통합 테스트 공통 위에 신고 테이블 정리·채팅 항목 심기·신고 요청을 더한다.
 *
 * <p>신고 행만 지우고 설정 행은 기본값으로 되돌린다 — {@code DatabaseCleaner.clear()}는 설정 행을 남기지만 앞 테스트가 바꾼
 * 값까지 되돌리지는 않는다.
 */
abstract class ChatReportIntegrationTestSupport extends ChatIntegrationTestSupport {

  static final String OUTCOME = "X-Report-Outcome";

  @Autowired JdbcTemplate db;

  private final HttpClient reportHttp = HttpClient.newHttpClient();

  @BeforeEach
  void resetReports() {
    db.update("DELETE FROM chat_report");
    db.update( // [비공개] 운영 값은 공개 저장소에서 제외
        """
        INSERT INTO chat_report_limit (id, window_ms, max_count) VALUES (1, 0, 0)
        ON CONFLICT (id) DO UPDATE SET window_ms = 0, max_count = 0
        """);
  }

  /** 채팅 테이블에 메시지를 직접 넣고 messageId를 돌려준다. */
  String seedMessage(String roomId, UUID author, String text) {
    String messageId = "m_" + UUID.randomUUID().toString().replace("-", "");
    Map<String, AttributeValue> item =
        Map.of(
            "roomId", AttributeValue.fromS(roomId),
            "messageId", AttributeValue.fromS(messageId),
            "userId", AttributeValue.fromS(author.toString()),
            "text", AttributeValue.fromS(text),
            "requestId", AttributeValue.fromS("seed0001"));
    dynamoDb.putItem(p -> p.tableName(tables.tableName()).item(item)).join();
    return messageId;
  }

  HttpResponse<String> report(UUID reporterOrNull, String roomId, String messageId, String body)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://localhost:"
                        + port
                        + "/v1/rooms/"
                        + roomId
                        + "/messages/"
                        + messageId
                        + "/reports"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (reporterOrNull != null) {
      request.header("Authorization", "Bearer " + TestTokens.access(reporterOrNull));
    }
    return reportHttp.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  HttpResponse<String> getPath(String path) throws Exception {
    return reportHttp.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
        HttpResponse.BodyHandlers.ofString());
  }

  /** 직접 입력 없는 본문. */
  static String reason(String code) {
    return "{\"reason\":\"" + code + "\"}";
  }

  /** 200 빈 본문을 확인하고 처리 구분 헤더 값을 돌려준다. */
  static String outcomeOf(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.body()).isEmpty();
    return response.headers().firstValue(OUTCOME).orElse(null);
  }

  int rowCount() {
    return db.queryForObject("SELECT count(*) FROM chat_report", Integer.class);
  }
}
