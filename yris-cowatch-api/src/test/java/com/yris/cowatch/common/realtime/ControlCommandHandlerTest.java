package com.yris.cowatch.common.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.ChatDelivery;
import com.yris.cowatch.common.event.RoomEndedEnvelope;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** 종료 집행의 순서 — 채팅 묶음 내보내기가 방 종료 알림보다 먼저다. 로컬 제어 경로와 브리지 경로가 이 집행기를 함께 쓴다. */
class ControlCommandHandlerTest {

  private static final String ROOM = "r_00000000000070008000000000000101";

  private final LocalSessionRegistry registry = mock(LocalSessionRegistry.class);
  private final RoomDetacher detacher = mock(RoomDetacher.class);
  private final RoomNotices notices = mock(RoomNotices.class);
  private final ChatDelivery chatDelivery = mock(ChatDelivery.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final ControlCommandHandler handler =
      new ControlCommandHandler(
          registry, detacher, notices, chatDelivery, new RealtimeMetrics(meters));
  private final RoomEndedEnvelope ended =
      new RoomEndedEnvelope("e_X", ROOM, Instant.parse("2026-10-01T00:00:00Z"), "EMPTY_TIMEOUT");

  @Test
  @DisplayName("종료는 그 방 채팅 묶음을 먼저 내보낸 뒤 방 종료 알림을 보낸다")
  void flushesChatBeforeBroadcastingEnded() {
    when(registry.connectionsInRoom(ROOM)).thenReturn(List.of());

    handler.end(ROOM, ended);

    InOrder order = inOrder(chatDelivery, notices);
    order.verify(chatDelivery).flushRoom(ROOM);
    order.verify(notices).broadcastEnded(ended);
  }

  @Test
  @DisplayName("채팅 묶음 내보내기가 예외를 던져도 종료 알림은 나가고 채팅 전달 실패를 센다")
  void endsEvenWhenFlushFails() {
    when(registry.connectionsInRoom(ROOM)).thenReturn(List.of());
    doThrow(new IllegalStateException("broken")).when(chatDelivery).flushRoom(ROOM);

    handler.end(ROOM, ended);

    InOrder order = inOrder(chatDelivery, notices);
    order.verify(chatDelivery).flushRoom(ROOM);
    order.verify(notices).broadcastEnded(ended);
    assertThat(meters.counter("yris.realtime.chat.delivery.failed").count()).isEqualTo(1);
  }
}
