package com.yris.cowatch.chat.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.chat.dto.interdomain.query.RecentMessagesQuery;
import com.yris.cowatch.chat.dto.interdomain.result.ChatMessageResult;
import com.yris.cowatch.common.config.ChatDynamoDbConfig;
import com.yris.cowatch.common.profile.DisplayNameResolver;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;

class ChatHistoryServiceTest {

  private static final String ROOM = "r_room";
  private static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final RecentMessagesQuery QUERY = new RecentMessagesQuery(ROOM, U1);

  private final RoomAccess roomAccess = mock(RoomAccess.class);
  private final DynamoDbAsyncClient dynamoDb = mock(DynamoDbAsyncClient.class);
  private final DisplayNameResolver displayNames = mock(DisplayNameResolver.class);
  private final ChatHistoryService service =
      new ChatHistoryService(
          roomAccess,
          dynamoDb,
          new ChatDynamoDbConfig.Properties("ap-northeast-2", null, "chat"),
          displayNames);

  @Test
  @DisplayName("저장소가 최신순으로 준 항목을 오래된 것부터 닉네임과 함께 준다")
  void returnsOldestFirstWithNicknames() {
    storageReturns(item("m_2", U1, "둘"), item("m_1", U2, "하나"));
    when(displayNames.resolve(anyString(), eq(Set.of(U1, U2))))
        .thenReturn(
            Map.of(U1, new com.yris.cowatch.common.profile.DisplayName(U1, "민우", "001233")));

    assertThat(service.recent(QUERY))
        .extracting(ChatMessageResult::messageId, ChatMessageResult::nickname)
        .containsExactly(tuple("m_1", null), tuple("m_2", "민우"));
  }

  @Test
  @DisplayName("닉네임 조회가 실패해도 닉네임 없이 준다")
  void returnsWithoutNicknameWhenLookupFails() {
    storageReturns(item("m_1", U1, "하나"));
    when(displayNames.resolve(anyString(), any()))
        .thenThrow(new IllegalStateException("core down"));

    assertThat(service.recent(QUERY))
        .extracting(ChatMessageResult::messageId, ChatMessageResult::nickname)
        .containsExactly(tuple("m_1", null));
  }

  @Test
  @DisplayName("FDH-352 케이스 14 — 입장 항목은 kind=join · 본문·요청 ID·처리 상태 null로, 일반 메시지는 kind null로 준다")
  void returnsJoinItem() {
    storageReturns(
        Map.of(
            "roomId", AttributeValue.fromS(ROOM),
            "messageId", AttributeValue.fromS("m_2"),
            "userId", AttributeValue.fromS(U2.toString()),
            "kind", AttributeValue.fromS("join")),
        item("m_1", U1, "하나"));
    when(displayNames.resolve(anyString(), eq(Set.of(U1, U2)))).thenReturn(Map.of());

    assertThat(service.recent(QUERY))
        .extracting(
            ChatMessageResult::messageId,
            ChatMessageResult::userId,
            ChatMessageResult::text,
            ChatMessageResult::requestId,
            ChatMessageResult::moderation,
            ChatMessageResult::kind)
        .containsExactly(
            tuple("m_1", U1, "하나", "req12345", null, null),
            tuple("m_2", U2, null, null, null, "join"));
  }

  @Test
  @DisplayName("FDH-352 케이스 15 — userId가 없거나 UUID가 아닌 항목만 빼고 나머지를 준다")
  void skipsItemWithoutUser() {
    storageReturns(
        item("m_3", U1, "셋"),
        Map.of(
            "roomId", AttributeValue.fromS(ROOM),
            "messageId", AttributeValue.fromS("m_2"),
            "text", AttributeValue.fromS("작성자 없음")),
        Map.of(
            "roomId", AttributeValue.fromS(ROOM),
            "messageId", AttributeValue.fromS("m_1"),
            "userId", AttributeValue.fromS("not-a-uuid"),
            "text", AttributeValue.fromS("작성자 깨짐")));
    when(displayNames.resolve(anyString(), eq(Set.of(U1)))).thenReturn(Map.of());

    assertThat(service.recent(QUERY))
        .extracting(ChatMessageResult::messageId)
        .containsExactly("m_3");
  }

  @Test
  @DisplayName("참여자가 아니면 저장소를 조회하지 않고 거부를 그대로 던진다")
  void rejectsNonMemberBeforeQuery() {
    doThrow(new RoomAccessException(RoomErrorCode.NOT_A_MEMBER))
        .when(roomAccess)
        .requireMember(ROOM, U1);

    assertThatThrownBy(() -> service.recent(QUERY))
        .isInstanceOfSatisfying(
            RoomAccessException.class,
            denied -> assertThat(denied.errorCode()).isEqualTo(RoomErrorCode.NOT_A_MEMBER));
    verifyNoInteractions(dynamoDb);
  }

  @Test
  @DisplayName("저장소 조회가 실패하면 chat-unavailable로 거부한다")
  void rejectsWhenStorageFails() {
    when(dynamoDb.query(anyQuery()))
        .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("storage down")));

    assertThatThrownBy(() -> service.recent(QUERY))
        .isInstanceOfSatisfying(
            ChatException.class,
            rejected -> assertThat(rejected.errorCode()).isEqualTo(ChatErrorCode.UNAVAILABLE));
  }

  @SafeVarargs
  private void storageReturns(Map<String, AttributeValue>... items) {
    when(dynamoDb.query(anyQuery()))
        .thenReturn(
            CompletableFuture.completedFuture(QueryResponse.builder().items(items).build()));
  }

  @SuppressWarnings("unchecked")
  private static Consumer<QueryRequest.Builder> anyQuery() {
    return any(Consumer.class);
  }

  private static Map<String, AttributeValue> item(String messageId, UUID userId, String text) {
    return Map.of(
        "roomId", AttributeValue.fromS(ROOM),
        "messageId", AttributeValue.fromS(messageId),
        "userId", AttributeValue.fromS(userId.toString()),
        "text", AttributeValue.fromS(text),
        "requestId", AttributeValue.fromS("req12345"));
  }
}
