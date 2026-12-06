package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse;

/**
 * 입장 알림 리스너 — SPEC-FDH-237-join-api §4 케이스 7~9·11·13. 실제 DynamoDB·방송은 {@code
 * JoinNoticeIntegrationTest}가 본다.
 */
class JoinNoticeListenerTest {

  private static final String ROOM = "r_room";
  private static final UUID USER = UUID.fromString("00000000-0000-7000-8000-000000000002");

  private final ChatExecutor chatExecutor = new ChatExecutor(new SimpleMeterRegistry(), 1);
  private final ChatRoomSettingService settings = mock(ChatRoomSettingService.class);
  private final DynamoDbAsyncClient dynamoDb = mock(DynamoDbAsyncClient.class);
  private final MessageIds messageIds = mock(MessageIds.class);
  private final DisplayNameResolver displayNames = mock(DisplayNameResolver.class);
  private final RoomEventBus roomEventBus = mock(RoomEventBus.class);
  private final JoinNoticeListener listener =
      new JoinNoticeListener(
          chatExecutor,
          settings,
          dynamoDb,
          new ChatDynamoDbConfig.Properties("ap-northeast-2", null, "chat"),
          messageIds,
          displayNames,
          roomEventBus,
          new MessageExpiry(
              Clock.fixed(Instant.parse("2026-10-29T00:00:00Z"), ZoneOffset.UTC),
              Duration.ofDays(90)));

  @AfterEach
  void shutdown() {
    chatExecutor.shutdown();
  }

  @Test
  @org.junit.jupiter.api.DisplayName(
      "케이스 7 — 켜져 있으면 kind=join 항목을 만료 칸(저장 시각 + 90일)과 함께 조건부 저장하고 i u n k t 원소를 방송한다")
  void storesAndBroadcasts() {
    when(settings.joinNoticeEnabled(ROOM)).thenReturn(true);
    when(messageIds.next()).thenReturn("m_1");
    when(dynamoDb.putItem(any(PutItemRequest.class)))
        .thenReturn(CompletableFuture.completedFuture(PutItemResponse.builder().build()));
    when(displayNames.resolve(anyString(), eq(Set.of(USER))))
        .thenReturn(Map.of(USER, new DisplayName(USER, "영표", "000412")));

    listener.onJoined(new RoomJoined(ROOM, USER, Instant.EPOCH, false));

    ArgumentCaptor<Object> element = ArgumentCaptor.forClass(Object.class);
    verify(roomEventBus, timeout(2_000))
        .publish(eq(ROOM), eq("chat"), eq("chat.message"), element.capture());
    assertThat(element.getValue())
        .isEqualTo(
            new ChatWireElement("m_1", USER.toString(), "영표", "000412", null, null, null, "join"));
    ArgumentCaptor<PutItemRequest> put = ArgumentCaptor.forClass(PutItemRequest.class);
    verify(dynamoDb).putItem(put.capture());
    assertThat(put.getValue().tableName()).isEqualTo("chat");
    assertThat(put.getValue().conditionExpression()).isEqualTo("attribute_not_exists(messageId)");
    assertThat(put.getValue().item())
        .isEqualTo(
            Map.of(
                "roomId",
                AttributeValue.fromS(ROOM),
                "messageId",
                AttributeValue.fromS("m_1"),
                "userId",
                AttributeValue.fromS(USER.toString()),
                "kind",
                AttributeValue.fromS("join"),
                "expiresAt",
                AttributeValue.fromN(
                    Long.toString(
                        Instant.parse("2026-10-29T00:00:00Z")
                            .plus(Duration.ofDays(90))
                            .getEpochSecond()))));
  }

  @Test
  @org.junit.jupiter.api.DisplayName("닉네임 조회가 실패하면 n·k 없이 방송한다")
  void broadcastsWithoutNickname() {
    when(settings.joinNoticeEnabled(ROOM)).thenReturn(true);
    when(messageIds.next()).thenReturn("m_1");
    when(dynamoDb.putItem(any(PutItemRequest.class)))
        .thenReturn(CompletableFuture.completedFuture(PutItemResponse.builder().build()));
    when(displayNames.resolve(anyString(), any()))
        .thenThrow(new IllegalStateException("core down"));

    listener.onJoined(new RoomJoined(ROOM, USER, Instant.EPOCH, false));

    verify(roomEventBus, timeout(2_000))
        .publish(
            ROOM,
            "chat",
            "chat.message",
            new ChatWireElement("m_1", USER.toString(), null, null, null, null, null, "join"));
  }

  @Test
  @org.junit.jupiter.api.DisplayName("케이스 8 — 방장이 껐으면 저장도 방송도 하지 않는다")
  void skipsWhenTurnedOff() throws Exception {
    CountDownLatch read = new CountDownLatch(1);
    when(settings.joinNoticeEnabled(ROOM))
        .thenAnswer(
            invocation -> {
              read.countDown();
              return false;
            });

    listener.onJoined(new RoomJoined(ROOM, USER, Instant.EPOCH, false));

    assertThat(read.await(2, TimeUnit.SECONDS)).isTrue();
    drain();
    verifyNoInteractions(dynamoDb, roomEventBus, messageIds);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("케이스 9 — 시스템 계정의 입장은 설정도 읽지 않는다")
  void skipsSystemAccount() {
    listener.onJoined(new RoomJoined(ROOM, USER, Instant.EPOCH, true));

    drain();
    verifyNoInteractions(settings, dynamoDb, roomEventBus, messageIds);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("케이스 11 — 저장이 실패하면 WARN 한 줄을 남기고 방송·재시도하지 않는다")
  void logsStoreFailure() {
    when(settings.joinNoticeEnabled(ROOM)).thenReturn(true);
    when(messageIds.next()).thenReturn("m_1");
    when(dynamoDb.putItem(any(PutItemRequest.class)))
        .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("dynamo down")));

    try (CapturedLogs logs = CapturedLogs.of(JoinNoticeListener.class)) {
      listener.onJoined(new RoomJoined(ROOM, USER, Instant.EPOCH, false));

      Awaitility.await()
          .atMost(java.time.Duration.ofSeconds(2))
          .until(() -> !logs.events().isEmpty());
      drain();
      assertThat(logs.events())
          .singleElement()
          .satisfies(
              line -> {
                assertThat(line.level()).isEqualTo("WARN");
                assertThat(line.message())
                    .isEqualTo(
                        "chat join notice store failed roomId=r_room userId="
                            + USER
                            + " cause=java.lang.IllegalStateException: dynamo down");
              });
    }
    verify(dynamoDb).putItem(any(PutItemRequest.class));
    verifyNoInteractions(roomEventBus);
  }

  @Test
  @org.junit.jupiter.api.DisplayName("저장 뒤 방송이 실패하면 저장 실패와 다른 WARN 한 줄을 남긴다")
  void logsBroadcastFailure() {
    when(settings.joinNoticeEnabled(ROOM)).thenReturn(true);
    when(messageIds.next()).thenReturn("m_1");
    when(dynamoDb.putItem(any(PutItemRequest.class)))
        .thenReturn(CompletableFuture.completedFuture(PutItemResponse.builder().build()));
    when(displayNames.resolve(anyString(), eq(Set.of(USER)))).thenReturn(Map.of());
    org.mockito.Mockito.doThrow(new IllegalStateException("bus down"))
        .when(roomEventBus)
        .publish(eq(ROOM), eq("chat"), eq("chat.message"), any());

    try (CapturedLogs logs = CapturedLogs.of(JoinNoticeListener.class)) {
      listener.onJoined(new RoomJoined(ROOM, USER, Instant.EPOCH, false));

      Awaitility.await()
          .atMost(java.time.Duration.ofSeconds(2))
          .until(() -> !logs.events().isEmpty());
      drain();
      assertThat(logs.events())
          .singleElement()
          .satisfies(
              line ->
                  assertThat(line.message())
                      .isEqualTo(
                          "chat join notice broadcast failed roomId=r_room userId="
                              + USER
                              + " messageId=m_1 cause=java.lang.IllegalStateException: bus down"));
    }
  }

  @Test
  @org.junit.jupiter.api.DisplayName("케이스 13 — 처리가 3초 걸려도 입장 쪽 호출은 기다리지 않고 돌아간다")
  void returnsImmediately() {
    when(settings.joinNoticeEnabled(ROOM))
        .thenAnswer(
            invocation -> {
              Thread.sleep(3_000);
              return false;
            });

    long started = System.nanoTime();
    listener.onJoined(new RoomJoined(ROOM, USER, Instant.EPOCH, false));

    assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(500);
  }

  /** 앞서 넘긴 일이 끝날 때까지 기다린다 — 스레드 하나인 풀에 빈 일을 하나 넣고 그 일이 돌기를 본다. */
  private void drain() {
    CountDownLatch done = new CountDownLatch(1);
    chatExecutor.execute(done::countDown);
    try {
      assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AssertionError(e);
    }
  }
}
