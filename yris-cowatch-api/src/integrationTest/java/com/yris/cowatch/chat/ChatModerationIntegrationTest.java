package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import tools.jackson.databind.JsonNode;

/** 클린챗 판정이 저장·방송·최근 대화에 싣는 처리 상태 — SPEC-FDH-240-cleanbot-api §4 통합 케이스 23~27(운영 목록). */
class ChatModerationIntegrationTest extends ChatIntegrationTestSupport {

  @AfterEach
  void clearSettings() {
    jdbc.update("DELETE FROM chat_user_setting");
  }

  @Test
  @DisplayName("24 — 통과는 moderation=clean으로 저장하고 원소에서 f를 뺀다")
  void omitsCleanInRealtime() throws Exception {
    Client u1 = connect(U1).subscribeChat(R1);

    u1.sendText(R1, "clean123", "안녕");

    assertThat(u1.nextChat().has("f")).isFalse();
    assertThat(items(R1).getFirst().get("moderation").s()).isEqualTo("clean");
  }

  @Test
  @DisplayName("26 — 재전송은 새 본문을 판정하지 않고 저장된 본문·처리 상태로 방송하고 항목은 그대로 하나다")
  void resendBroadcastsStoredItem() throws Exception {
    String messageId = "m_0000000000007000800000000000aaaa";
    dynamoDb
        .putItem(
            p ->
                p.tableName(tables.tableName())
                    .item(
                        Map.of(
                            "roomId", AttributeValue.fromS(R1),
                            "messageId", AttributeValue.fromS(messageId),
                            "userId", AttributeValue.fromS(U1.toString()),
                            "text", AttributeValue.fromS("안녕"),
                            "requestId", AttributeValue.fromS("resend12"),
                            "moderation", AttributeValue.fromS("clean"))))
        .join();
    redis.opsForValue().set(idempotencyKey(R1, U1, "resend12"), messageId);
    Client u1 = connect(U1).subscribeChat(R1);

    u1.sendText(R1, "resend12", "시발");

    JsonNode element = u1.nextChat();
    assertThat(element.get("i").asString()).isEqualTo(messageId);
    assertThat(element.get("b").asString()).isEqualTo("안녕");
    assertThat(element.has("f")).isFalse();
    assertThat(items(R1)).hasSize(1);
    assertThat(items(R1).getFirst().get("text").s()).isEqualTo("안녕");
  }
}
