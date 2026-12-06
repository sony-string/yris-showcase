package com.yris.cowatch.chat;

import static com.yris.cowatch.common.stub.StubFixtures.R1;
import static com.yris.cowatch.common.stub.StubFixtures.U1;
import static com.yris.cowatch.common.stub.StubFixtures.U2;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

import com.yris.cowatch.TestcontainersConfiguration;
import com.yris.cowatch.chat.dto.interdomain.command.SendChatCommand;
import com.yris.cowatch.chat.service.ChatSendService;
import com.yris.cowatch.chat.service.MessageIds;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import tools.jackson.databind.JsonNode;

@ExtendWith(OutputCaptureExtension.class)
class ChatSendFailureIntegrationTest extends ChatIntegrationTestSupport {

  private static final String FIXED_ID = "m_0192b3c45d6e7f809a1b2c3d4e5f6a7b";

  @MockitoBean MessageIds messageIds;
  @MockitoSpyBean RoomAccess roomAccess;
  @Autowired DataSource dataSource;
  @Autowired ChatSendService sendService;

  @Test
  @DisplayName("messageId가 다른 메시지와 겹치면 방송 없이 chat-unavailable로 알리고 재전송 확인 키와 도배 기록을 지운다")
  void rejectsMessageIdCollision(CapturedOutput output) throws Exception {
    when(messageIds.next()).thenReturn(FIXED_ID);
    dynamoDb
        .putItem(
            p ->
                p.tableName(tables.tableName())
                    .item(
                        Map.of(
                            "roomId", AttributeValue.fromS(R1),
                            "messageId", AttributeValue.fromS(FIXED_ID),
                            "userId", AttributeValue.fromS(U2.toString()),
                            "text", AttributeValue.fromS("먼저 쓴 글"),
                            "requestId", AttributeValue.fromS("other123"))))
        .join();
    Client u1 = connect(U1).subscribeChat(R1);

    u1.sendText(R1, "coll1234", "겹친 번호");

    JsonNode error = u1.nextError();
    assertThat(error.get("type").asString()).isEqualTo("chat-unavailable");
    assertThat(error.get("status").asInt()).isEqualTo(503);
    assertThat(u1.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
    assertThat(redis.opsForValue().get(idempotencyKey(R1, U1, "coll1234"))).isNull();
    // 되돌리지 않으면 재전송이 새 messageId로 다시 수락되어 한 메시지를 두 번 센다
    assertThat(redis.opsForZSet().zCard("cowatch:chat:room:" + R1 + ":flood:" + U1)).isZero();
    assertThat(output).contains("chat messageId collision").doesNotContain("겹친 번호");
  }

  @Test
  @DisplayName("저장소가 응답하지 않으면 2초 남짓에 chat-unavailable로 알리고 방송하지 않는다")
  void failsWithinTwoSecondsWhenStorageHangs() throws Exception {
    when(messageIds.next()).thenReturn(FIXED_ID);
    Client u1 = connect(U1).subscribeChat(R1);

    TestcontainersConfiguration.pauseDynamoDb();
    try {
      long started = System.nanoTime();
      u1.sendText(R1, "slow1234", "느린 저장");

      JsonNode error = u1.errors.poll(4, TimeUnit.SECONDS);
      long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

      assertThat(error.get("type").asString()).isEqualTo("chat-unavailable");
      assertThat(elapsedMs).isLessThan(2_700);
      assertThat(u1.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
    } finally {
      TestcontainersConfiguration.unpauseDynamoDb();
    }
  }

  @Test
  @DisplayName("저장이 멈춰 있어도 전송 50건의 접수가 저장을 기다리지 않고 바로 끝난다")
  void doesNotBlockCallerWhileStoring() throws Exception {
    when(messageIds.next()).thenReturn(FIXED_ID);

    TestcontainersConfiguration.pauseDynamoDb();
    try {
      long started = System.nanoTime();
      for (int n = 0; n < 50; n++) {
        sendService.send(
            new SendChatCommand(
                R1,
                U1,
                "no-session",
                String.format("busy%04d", n),
                "대기",
                null,
                null,
                UsageContext.NONE));
      }
      long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

      assertThat(elapsedMs).isLessThan(1_000);
      // 멈춘 저장 50건이 제한 시간으로 끝날 때까지 기다린다 — 다음 테스트에 늦은 저장이 섞이지 않게
      Thread.sleep(2_500);
    } finally {
      TestcontainersConfiguration.unpauseDynamoDb();
    }
  }

  @Test
  @DisplayName("Redis가 응답하지 않으면 방 참여 판정에서 막혀 chat-unavailable로 알리고 저장·방송하지 않는다")
  void failsWhenRoomCheckHangs(CapturedOutput output) throws Exception {
    when(messageIds.next()).thenReturn(FIXED_ID);
    Client u1 = connect(U1).subscribeChat(R1);

    TestcontainersConfiguration.pauseRedis();
    try {
      u1.sendText(R1, "redi1234", "Redis 멈춤");

      assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-unavailable");
      assertThat(u1.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(items(R1)).isEmpty();
      assertThat(output).contains("chat room check failed").doesNotContain("Redis 멈춤");
    } finally {
      TestcontainersConfiguration.unpauseRedis();
    }
  }

  @Test
  @DisplayName("Redis에 없는 방을 되살리다 DB 연결을 얻지 못하면 chat-unavailable로 알리고 저장·방송하지 않는다")
  void failsWhenRestoreCannotGetConnection(CapturedOutput output) throws Exception {
    when(messageIds.next()).thenReturn(FIXED_ID);
    Client u1 = connect(U1).subscribeChat(R1);
    redis.execute(
        (org.springframework.data.redis.core.RedisCallback<Object>)
            connection -> {
              connection.serverCommands().flushAll();
              return null;
            });

    List<Connection> held = new ArrayList<>();
    try {
      holdAllConnections(held);
      u1.sendText(R1, "rest1234", "연결 없음");

      JsonNode error = u1.errors.poll(8, TimeUnit.SECONDS);
      assertThat(error).isNotNull();
      assertThat(error.get("type").asString()).isEqualTo("chat-unavailable");
      assertThat(output).contains("chat room check failed").doesNotContain("연결 없음");
    } finally {
      for (Connection connection : held) {
        connection.close();
      }
    }
    assertThat(u1.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
    assertThat(requestIdsIn(R1)).doesNotContain("rest1234");
  }

  /** 저장된 항목의 requestId — 앞 테스트의 늦은 저장이 섞여도 이 테스트가 보낸 것만 가려 본다. */
  private List<String> requestIdsIn(String roomId) {
    return items(roomId).stream().map(item -> item.get("requestId").s()).toList();
  }

  /** 연결 풀이 더 내줄 것이 없을 때까지 연결을 붙잡는다 — 마지막 요청이 연결 대기 한도만큼 기다린 뒤 끝난다. */
  private void holdAllConnections(List<Connection> held) {
    while (true) {
      try {
        held.add(dataSource.getConnection());
      } catch (SQLException exhausted) {
        return;
      }
    }
  }

  @Test
  @DisplayName("방 판정을 통과한 뒤 재전송 확인 키에서 Redis가 멈추면 chat-unavailable로 알리고 저장·방송하지 않는다")
  void failsWhenClaimHangs(CapturedOutput output) throws Exception {
    when(messageIds.next()).thenReturn(FIXED_ID);
    Client u1 = connect(U1).subscribeChat(R1);
    doNothing().when(roomAccess).requireMember(R1, U1);

    TestcontainersConfiguration.pauseRedis();
    try {
      u1.sendText(R1, "clai1234", "확인 키 멈춤");

      assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-unavailable");
      assertThat(u1.chat.poll(QUIET.toMillis(), TimeUnit.MILLISECONDS)).isNull();
      assertThat(requestIdsIn(R1)).doesNotContain("clai1234");
      assertThat(output)
          .contains("chat send failed")
          .doesNotContain("chat room check failed")
          .doesNotContain("확인 키 멈춤");
    } finally {
      TestcontainersConfiguration.unpauseRedis();
    }
  }

  @Test
  @DisplayName("저장이 실패하면(messageId 충돌) chat_send를 남기지 않는다")
  void skipsUsageEventWhenStoreFails() throws Exception {
    when(messageIds.next()).thenReturn(FIXED_ID);
    dynamoDb
        .putItem(
            p ->
                p.tableName(tables.tableName())
                    .item(
                        Map.of(
                            "roomId", AttributeValue.fromS(R1),
                            "messageId", AttributeValue.fromS(FIXED_ID),
                            "userId", AttributeValue.fromS(U2.toString()),
                            "text", AttributeValue.fromS("먼저 쓴 글"),
                            "requestId", AttributeValue.fromS("other123"))))
        .join();
    Client u1 = connect(U1).subscribeChat(R1);
    try (CapturedLogs logs = CapturedLogs.named("yris.event")) {
      u1.sendText(R1, "fail1234", "실패");

      assertThat(u1.nextError().get("type").asString()).isEqualTo("chat-unavailable");
      Thread.sleep(QUIET.toMillis());
      assertThat(logs.events()).noneMatch(e -> e.message().equals("cowatch.chat_send"));
    }
  }
}
