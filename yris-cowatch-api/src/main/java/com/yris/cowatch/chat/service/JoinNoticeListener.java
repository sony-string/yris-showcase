package com.yris.cowatch.chat.service;

import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.event.RoomEventBus;
import com.yris.cowatch.common.event.RoomJoined;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

/**
 * 입장 알림(FDH-352) — 새 참여({@link RoomJoined})마다 입장 항목을 채팅 테이블에 저장하고 방에 방송한다.
 *
 * <p>처리는 채팅 전용 스레드 풀에서 한다 — 입장 응답은 기다리지 않는다. 시스템 계정의 입장과 방장이 끈 방은 아무것도 하지 않는다. 설정 조회와 저장 사이에 트랜잭션을
 * 두지 않는다 — 그 사이 설정이 바뀌면 한 건이 바뀌기 전 값으로 처리된다.
 *
 * <p>전송 경로(재전송 확인·도배 판정·욕설 판정)와 Slack 채팅 알림·이용 사건 {@code chat_send}를 거치지 않는다 — 사람이 보낸 메시지가 아니다. 저장이
 * 실패하거나 제한 시간을 넘기면 WARN 한 줄로 끝내고 방송·재시도하지 않는다.
 */
@Slf4j
@Component
public class JoinNoticeListener {

  private final ChatExecutor chatExecutor;
  private final ChatRoomSettingService settings;
  private final DynamoDbAsyncClient dynamoDb;
  private final String tableName;
  private final MessageIds messageIds;
  private final DisplayNameResolver displayNames;
  private final RoomEventBus roomEventBus;
  private final MessageExpiry messageExpiry;

  public JoinNoticeListener(
      ChatExecutor chatExecutor,
      ChatRoomSettingService settings,
      DynamoDbAsyncClient dynamoDb,
      ChatDynamoDbConfig.Properties dynamoDbProperties,
      MessageIds messageIds,
      DisplayNameResolver displayNames,
      RoomEventBus roomEventBus,
      MessageExpiry messageExpiry) {
    this.chatExecutor = chatExecutor;
    this.settings = settings;
    this.dynamoDb = dynamoDb;
    this.tableName = dynamoDbProperties.tableName();
    this.messageIds = messageIds;
    this.displayNames = displayNames;
    this.roomEventBus = roomEventBus;
    this.messageExpiry = messageExpiry;
  }

  /** 풀이 가득 차 넘기지 못하면 저장 실패와 같이 남기고 버린다 — 입장은 실패시키지 않는다. */
  @EventListener
  void onJoined(RoomJoined joined) {
    if (joined.systemAccount()) {
      return;
    }
    try {
      chatExecutor.execute(() -> announce(joined));
    } catch (RejectedExecutionException e) {
      warn(joined, e);
    }
  }

  private void announce(RoomJoined joined) {
    String roomId = joined.roomId();
    String messageId;
    Map<String, AttributeValue> item;
    try {
      if (!settings.joinNoticeEnabled(roomId)) {
        return;
      }
      messageId = messageIds.next();
      item =
          messageExpiry.apply(
              Map.of(
                  "roomId", AttributeValue.fromS(roomId),
                  "messageId", AttributeValue.fromS(messageId),
                  "userId", AttributeValue.fromS(joined.userId().toString()),
                  "kind", AttributeValue.fromS(MessageKind.JOIN.wireValue())));
    } catch (RuntimeException e) {
      warn(joined, e);
      return;
    }
    dynamoDb
        .putItem(
            PutItemRequest.builder()
                .tableName(tableName)
                .item(item)
                .conditionExpression("attribute_not_exists(messageId)")
                .build())
        .thenRunAsync(() -> broadcast(joined, messageId), chatExecutor::execute)
        .exceptionally(
            e -> {
              warn(joined, e);
              return null;
            });
  }

  /** 닉네임 조회가 실패하면 {@code n}·{@code k} 없이 방송한다 — 일반 메시지와 같다. */
  private void broadcast(RoomJoined joined, String messageId) {
    DisplayName name = null;
    try {
      name = displayNames.resolve(joined.roomId(), Set.of(joined.userId())).get(joined.userId());
    } catch (RuntimeException e) {
      log.warn(
          "chat join notice nickname lookup failed roomId={} userId={} messageId={} cause={}",
          joined.roomId(),
          joined.userId(),
          messageId,
          e.toString());
    }
    try {
      roomEventBus.publish(
          joined.roomId(),
          "chat",
          "chat.message",
          new ChatWireElement(
              messageId,
              joined.userId().toString(),
              name == null ? null : name.nickname(),
              name == null ? null : name.nicknameCode(),
              null,
              null,
              null,
              MessageKind.JOIN.wireValue()));
    } catch (RuntimeException e) {
      // 저장은 끝났다 — 실시간에서만 빠지고 최근 50개에는 남는다.
      log.warn(
          "chat join notice broadcast failed roomId={} userId={} messageId={} cause={}",
          joined.roomId(),
          joined.userId(),
          messageId,
          e.toString());
    }
  }

  private static void warn(RoomJoined joined, Throwable e) {
    Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
    log.warn(
        "chat join notice store failed roomId={} userId={} cause={}",
        joined.roomId(),
        joined.userId(),
        cause.toString());
  }
}
