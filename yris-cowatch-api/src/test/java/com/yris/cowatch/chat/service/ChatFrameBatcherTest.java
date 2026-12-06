package com.yris.cowatch.chat.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.SimpMessageSendingOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** 주기 작업은 시작하지 않고 {@code flush()}를 직접 불러 한 주기를 재현한다. */
class ChatFrameBatcherTest {

  private final SimpMessageSendingOperations messaging = mock(SimpMessageSendingOperations.class);
  private final ChatFrameBatcher batcher = new ChatFrameBatcher(messaging);

  private static JsonNode node(String text) {
    return JsonNodeFactory.instance.stringNode(text);
  }

  @Test
  @DisplayName("방별로 넘긴 순서 그대로 배열 하나씩 보낸다")
  void batchesPerRoomInOrder() {
    batcher.deliver("r1", node("a"));
    batcher.deliver("r2", node("d"));
    batcher.deliver("r1", node("b"));
    batcher.deliver("r1", node("c"));

    batcher.flush();

    verify(messaging)
        .convertAndSend("/topic/rooms/r1/chat", List.of(node("a"), node("b"), node("c")));
    verify(messaging).convertAndSend("/topic/rooms/r2/chat", List.of(node("d")));
    verifyNoMoreInteractions(messaging);
  }

  @Test
  @DisplayName("쌓인 것이 없으면 아무것도 보내지 않는다")
  void sendsNothingWhenEmpty() {
    batcher.flush();

    verifyNoInteractions(messaging);
  }

  @Test
  @DisplayName("한 번 보낸 원소는 다음 주기에 다시 보내지 않는다")
  void doesNotResendFlushedElements() {
    batcher.deliver("r1", node("a"));

    batcher.flush();
    batcher.flush();

    verify(messaging).convertAndSend("/topic/rooms/r1/chat", List.of(node("a")));
    verifyNoMoreInteractions(messaging);
  }

  @Test
  @DisplayName("한 방 전송이 실패해도 같은 주기의 다른 방은 보낸다")
  void sendsOtherRoomsAfterFailure() {
    failSendsTo("r1");
    batcher.deliver("r1", node("a"));
    batcher.deliver("r2", node("b"));

    batcher.flush();

    verify(messaging).convertAndSend("/topic/rooms/r2/chat", List.of(node("b")));
  }

  @Test
  @DisplayName("한 방 전송이 실패해도 다음 주기는 보낸다")
  void keepsGoingAfterFailure() {
    failSendsTo("r1");
    batcher.deliver("r1", node("a"));
    batcher.flush();

    batcher.deliver("r2", node("c"));
    batcher.flush();

    verify(messaging).convertAndSend("/topic/rooms/r2/chat", List.of(node("c")));
  }

  @Test
  @DisplayName("서버가 꺼질 때 남은 원소를 내보낸다")
  void flushesOnShutdown() {
    batcher.deliver("r1", node("a"));

    batcher.shutdown();

    verify(messaging).convertAndSend("/topic/rooms/r1/chat", List.of(node("a")));
  }

  private void failSendsTo(String roomId) {
    doThrow(new MessageDeliveryException("broker down"))
        .when(messaging)
        .convertAndSend(eq("/topic/rooms/" + roomId + "/chat"), any(Object.class));
  }

  @Test
  @DisplayName("방 하나를 지금 비우면 그 방 것만 보내고, 다음 주기에는 남은 방만 보낸다")
  void flushesOneRoomNow() {
    batcher.deliver("r1", node("a"));
    batcher.deliver("r2", node("b"));

    batcher.flushRoom("r1");
    batcher.flush();

    verify(messaging).convertAndSend("/topic/rooms/r1/chat", List.of(node("a")));
    verify(messaging).convertAndSend("/topic/rooms/r2/chat", List.of(node("b")));
    verifyNoMoreInteractions(messaging);
  }
}
