package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.testsupport.CapturedLogs;
import com.yris.cowatch.testsupport.TestTokens;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import tools.jackson.databind.JsonNode;

/**
 * 메시지 종류와 입장 알림 — SPEC-FDH-237-join-api §4. 표시 이름의 {@code 케이스 n}은 그 표의 번호다.
 *
 * <p>입장 알림은 방 도메인이 내는 {@link RoomJoined}를 직접 내서 본다 — 「새 참여일 때만 낸다」(케이스 10)는 방 도메인 테스트가 본다.
 */
class JoinNoticeIntegrationTest extends ChatReportIntegrationTestSupport {

  @Autowired ApplicationEventPublisher events;

  @BeforeEach
  void clearRoomSettings() {
    jdbc.update("DELETE FROM chat_room_setting");
  }

  @Nested
  @DisplayName("메시지 종류")
  class Kinds {

    @Test
    @DisplayName("케이스 2 — 사람이 notice를 보내면 chat-invalid-request이고 아무것도 남기지 않는다")
    void rejectsNoticeFromPerson() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      u1.send(R1, "notice01", "{\"text\":\"안내\",\"kind\":\"notice\"}");

      JsonNode error = u1.nextError();
      assertThat(error.get("type").asString()).isEqualTo("chat-invalid-request");
      assertThat(error.get("requestId").asString()).isEqualTo("notice01");
      assertThat(u1.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(items(R1)).isEmpty();
      assertThat(redis.keys("cowatch:chat:room:*")).isEmpty();
    }

    @Test
    @DisplayName("케이스 5 — 시스템 계정의 notice는 t=notice로 방송되고 저장되지 않아 최근 50개에 없다")
    void broadcastsBotNotice() throws Exception {
      Client bot = connectWithToken(TestTokens.systemAccess(U1)).subscribeChat(R1);
      Client u2 = connect(U2).subscribeChat(R1);

      bot.send(R1, "notice02", "{\"text\":\"곧 다음 화로 넘어가요\",\"kind\":\"notice\"}");

      JsonNode element = u2.nextChat();
      assertThat(element.get("t").asString()).isEqualTo("notice");
      assertThat(element.get("b").asString()).isEqualTo("곧 다음 화로 넘어가요");
      assertThat(element.get("c").asString()).isEqualTo("notice02");
      assertThat(element.get("u").asString()).isEqualTo(U1.toString());
      assertThat(items(R1)).isEmpty();
      assertThat(JSON.readTree(getMessages(R1, U2).body()).get("messages")).isEmpty();
    }

    @Test
    @DisplayName("케이스 6 — 시스템 계정도 종류 없이 보내면 저장되고 최근 50개에 남는다")
    void storesBotChat() throws Exception {
      Client bot = connectWithToken(TestTokens.systemAccess(U1)).subscribeChat(R1);

      bot.sendText(R1, "botchat1", "안녕하세요");

      assertThat(bot.nextChat().get("t")).isNull();
      assertThat(items(R1)).hasSize(1);
      assertThat(JSON.readTree(getMessages(R1, U2).body()).get("messages")).hasSize(1);
    }
  }

  @Nested
  @DisplayName("입장 알림")
  class Join {

    @Test
    @DisplayName("케이스 7·12 — 설정 행이 없으면 kind=join 항목 하나를 저장하고 i u n k t만 방송한다 — 재전송 확인·도배 키는 없다")
    void storesAndBroadcastsJoin() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      events.publishEvent(new RoomJoined(R1, U2, Instant.now(), false));

      JsonNode element = u1.nextChat();
      assertThat(element).isNotNull();
      assertThat(element.properties().stream().map(Map.Entry::getKey).toList())
          .containsExactlyInAnyOrder("i", "u", "n", "k", "t");
      assertThat(element.get("i").asString()).matches("^m_[0-9a-f]{32}$");
      assertThat(element.get("u").asString()).isEqualTo(U2.toString());
      assertThat(element.get("n").asString()).isEqualTo("영표");
      assertThat(element.get("t").asString()).isEqualTo("join");

      List<Map<String, AttributeValue>> items = items(R1);
      assertThat(items).hasSize(1);
      assertThat(items.getFirst().keySet())
          .containsExactlyInAnyOrder("roomId", "messageId", "userId", "kind", "expiresAt");
      assertThat(items.getFirst().get("kind").s()).isEqualTo("join");
      assertThat(items.getFirst().get("messageId").s()).isEqualTo(element.get("i").asString());
      assertThat(redis.keys("cowatch:chat:room:*")).isEmpty();
    }

    @Test
    @DisplayName("케이스 8 — 방장이 껐으면 항목도 방송도 없다")
    void skipsWhenTurnedOff() throws Exception {
      jdbc.update(
          "INSERT INTO chat_room_setting (room_id, join_notice_enabled, updated_at) VALUES (?, false, now())",
          R1);
      Client u1 = connect(U1).subscribeChat(R1);

      events.publishEvent(new RoomJoined(R1, U2, Instant.now(), false));

      assertThat(u1.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(items(R1)).isEmpty();
    }

    @Test
    @DisplayName("케이스 9 — 시스템 계정의 입장은 항목도 방송도 없다")
    void skipsSystemAccount() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);

      events.publishEvent(new RoomJoined(R1, U2, Instant.now(), true));

      assertThat(u1.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(items(R1)).isEmpty();
    }
  }

  @Nested
  @DisplayName("최근 50개 · 신고")
  class HistoryAndReport {

    @Test
    @DisplayName(
        "케이스 14 — 메시지 3과 입장 1을 시간순으로 주고, 입장 항목은 kind=join · text·requestId·moderation null이다")
    void includesJoinInHistory() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);
      u1.sendText(R1, "hist0001", "하나");
      u1.nextChat();
      events.publishEvent(new RoomJoined(R1, U2, Instant.now(), false));
      u1.nextChat();
      u1.sendText(R1, "hist0002", "둘");
      u1.nextChat();
      u1.sendText(R1, "hist0003", "셋");
      u1.nextChat();

      JsonNode messages = JSON.readTree(getMessages(R1, U1).body()).get("messages");

      assertThat(messages).hasSize(4);
      assertThat(messages.get(0).get("text").asString()).isEqualTo("하나");
      assertThat(messages.get(0).get("kind").isNull()).isTrue();
      JsonNode join = messages.get(1);
      assertThat(join.get("kind").asString()).isEqualTo("join");
      assertThat(join.get("sender").get("userId").asString()).isEqualTo(U2.toString());
      assertThat(join.get("sender").get("nickname").asString()).isEqualTo("영표");
      assertThat(join.get("text").isNull()).isTrue();
      assertThat(join.get("requestId").isNull()).isTrue();
      assertThat(join.get("moderation").isNull()).isTrue();
      assertThat(messages.get(3).get("text").asString()).isEqualTo("셋");
    }

    @Test
    @DisplayName("케이스 15 — userId 없는 손상 항목은 빼고 200으로 나머지를 준다")
    void skipsItemWithoutUser() throws Exception {
      seedMessage(R1, U2, "멀쩡함");
      dynamoDb
          .putItem(
              p ->
                  p.tableName(tables.tableName())
                      .item(
                          Map.of(
                              "roomId", AttributeValue.fromS(R1),
                              "messageId",
                                  AttributeValue.fromS("m_ffffffffffffffffffffffffffffffff"),
                              "text", AttributeValue.fromS("작성자 없음"))))
          .join();

      var response = getMessages(R1, U1);

      assertThat(response.statusCode()).isEqualTo(200);
      JsonNode messages = JSON.readTree(response.body()).get("messages");
      assertThat(messages).hasSize(1);
      assertThat(messages.get(0).get("text").asString()).isEqualTo("멀쩡함");
    }

    @Test
    @DisplayName("케이스 16 — 입장 항목을 신고하면 message-not-found로 거부하고 행을 쓰지 않는다")
    void rejectsReportOfJoin() throws Exception {
      Client u1 = connect(U1).subscribeChat(R1);
      events.publishEvent(new RoomJoined(R1, U2, Instant.now(), false));
      String joinId = u1.nextChat().get("i").asString();

      assertThat(outcomeOf(report(U1, R1, joinId, reason("ABUSE"))))
          .isEqualTo("rejected:message-not-found");
      assertThat(rowCount()).isZero();
    }
  }

  @Nested
  @DisplayName("체류시간")
  class Dwell {

    @Test
    @DisplayName("케이스 21 — 연결이 방을 구독했다 끊기면 room_leave 한 줄을 정수 dwell_sec로 남긴다")
    void recordsLeave() throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        Client u2 = connect(U2).subscribeChat(R1);
        u2.close();

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> !leaves(logs).isEmpty());
        assertThat(leaves(logs))
            .singleElement()
            .satisfies(line -> assertThat(line.keyValues().get("dwell_sec")).isEqualTo(0L));
      }
    }

    @Test
    @DisplayName("케이스 23 — 시스템 계정 연결은 끊겨도 남기지 않고 첫 연결 시각은 지운다")
    void skipsSystemAccount() throws Exception {
      try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
        Client bot = connectWithToken(TestTokens.systemAccess(U2)).subscribeChat(R1);
        assertThat(
                redis.opsForHash().hasKey("cowatch:presence:room:" + R1 + ":since", U2.toString()))
            .isTrue();
        bot.close();

        Awaitility.await()
            .atMost(Duration.ofSeconds(5))
            .until(
                () ->
                    !redis
                        .opsForHash()
                        .hasKey("cowatch:presence:room:" + R1 + ":since", U2.toString()));
        assertThat(leaves(logs)).isEmpty();
      }
    }

    private List<CapturedLogs.Event> leaves(CapturedLogs logs) {
      return logs.events().stream()
          .filter(line -> line.message().equals("cowatch.room_leave"))
          .toList();
    }
  }
}
