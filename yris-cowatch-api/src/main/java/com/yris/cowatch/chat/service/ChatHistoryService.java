package com.yris.cowatch.chat.service;

import com.yris.cowatch.chat.dto.interdomain.query.RecentMessagesQuery;
import com.yris.cowatch.chat.dto.interdomain.result.ChatMessageResult;
import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.profile.DisplayName;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.RoomAccess;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

/**
 * 최근 대화 조회 — 참여자 확인 → 최근 50개 → 작성자 닉네임 일괄 조회.
 *
 * <p>입장 항목(FDH-352, {@code kind = join})은 본문·요청 ID·처리 상태 없이 싣는다. 작성자({@code userId})가 없거나 UUID가 아닌
 * 항목은 그 항목만 빼고 WARN을 남긴다 — 항목 하나 때문에 조회 전체가 실패하지 않게.
 *
 * <p>강한 일관성 읽기를 쓴다. 저장 확인 뒤 방송하므로, 구독이 켜지기 직전에 저장·방송된 메시지는 실시간으로 오지 않고 이 조회만이 담을 수 있다 — 약한 일관성 읽기는
 * 그 메시지를 놓칠 수 있다.
 */
@Slf4j
@Service
public class ChatHistoryService {

  static final int LIMIT = 50;

  private final RoomAccess roomAccess;
  private final DynamoDbAsyncClient dynamoDb;
  private final String tableName;
  private final DisplayNameResolver displayNames;

  public ChatHistoryService(
      RoomAccess roomAccess,
      DynamoDbAsyncClient dynamoDb,
      ChatDynamoDbConfig.Properties dynamoDbProperties,
      DisplayNameResolver displayNames) {
    this.roomAccess = roomAccess;
    this.dynamoDb = dynamoDb;
    this.tableName = dynamoDbProperties.tableName();
    this.displayNames = displayNames;
  }

  /**
   * 최근 50개를 오래된 것부터 돌려준다. 회차와 무관하게 방 전체에서 센다.
   *
   * @param query 방과 조회하는 사용자
   * @throws com.yris.cowatch.common.room.RoomAccessException 참여자가 아니거나 방이 없거나 끝났으면
   * @throws ChatException 저장소 조회가 실패하면 {@link ChatErrorCode#UNAVAILABLE}
   */
  public List<ChatMessageResult> recent(RecentMessagesQuery query) {
    roomAccess.requireMember(query.roomId(), query.userId());

    List<Map<String, AttributeValue>> newestFirst;
    try {
      newestFirst =
          dynamoDb
              .query(
                  q ->
                      q.tableName(tableName)
                          .keyConditionExpression("roomId = :roomId")
                          .expressionAttributeValues(
                              Map.of(":roomId", AttributeValue.fromS(query.roomId())))
                          .consistentRead(true)
                          .scanIndexForward(false)
                          .limit(LIMIT))
              .join()
              .items();
    } catch (CompletionException e) {
      log.warn(
          "chat history query failed roomId={} userId={} cause={}",
          query.roomId(),
          query.userId(),
          e.getCause() == null ? e.toString() : e.getCause().toString());
      throw new ChatException(ChatErrorCode.UNAVAILABLE);
    }

    List<Map<String, AttributeValue>> oldestFirst =
        newestFirst.reversed().stream().filter(item -> hasAuthor(query.roomId(), item)).toList();
    Set<UUID> senders = new HashSet<>();
    oldestFirst.forEach(item -> senders.add(UUID.fromString(item.get("userId").s())));
    Map<UUID, DisplayName> names = resolveQuietly(query.roomId(), senders);

    return oldestFirst.stream().map(item -> toResult(item, names)).toList();
  }

  private static boolean hasAuthor(String roomId, Map<String, AttributeValue> item) {
    try {
      UUID.fromString(item.get("userId").s());
      return true;
    } catch (RuntimeException e) {
      AttributeValue messageId = item.get("messageId");
      log.warn(
          "chat history item has no valid author roomId={} messageId={}",
          roomId,
          messageId == null ? null : messageId.s());
      return false;
    }
  }

  private static ChatMessageResult toResult(
      Map<String, AttributeValue> item, Map<UUID, DisplayName> names) {
    UUID userId = UUID.fromString(item.get("userId").s());
    DisplayName name = names.get(userId);
    return new ChatMessageResult(
        item.get("messageId").s(),
        userId,
        name == null ? null : name.nickname(),
        name == null ? null : name.nicknameCode(),
        text(item, "text"),
        text(item, "requestId"),
        text(item, "moderation"),
        text(item, "kind"));
  }

  private static String text(Map<String, AttributeValue> item, String name) {
    AttributeValue value = item.get(name);
    return value == null ? null : value.s();
  }

  /** 닉네임 조회가 실패해도 조회는 성공시킨다 — 닉네임만 비운다. */
  private Map<UUID, DisplayName> resolveQuietly(String roomId, Set<UUID> userIds) {
    if (userIds.isEmpty()) {
      return Map.of();
    }
    try {
      return displayNames.resolve(roomId, userIds);
    } catch (RuntimeException e) {
      log.warn("chat history nickname lookup failed roomId={} cause={}", roomId, e.toString());
      return Map.of();
    }
  }
}
