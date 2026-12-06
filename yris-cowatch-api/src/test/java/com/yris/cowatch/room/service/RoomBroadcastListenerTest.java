package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.MemberKicked;
import com.yris.cowatch.common.event.RoomEventBus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

/** 강퇴 사건을 방 안 접속자에게 알리는 발행의 모양. */
class RoomBroadcastListenerTest {

  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final UUID TARGET = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");

  private final RoomEventBus bus = mock(RoomEventBus.class);
  private final RoomBroadcastListener listener = new RoomBroadcastListener(bus);

  @Test
  @DisplayName("강퇴는 그 방의 room 목적지로 room.member-kicked를 보내고 본문은 강퇴된 사용자 userId 하나다")
  void publishesMemberKicked() {
    listener.onKicked(
        new MemberKicked(ROOM, TARGET, HOST, Instant.parse("2026-09-30T01:00:00.123Z")));

    ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
    verify(bus).publish(eq(ROOM), eq("room"), eq("room.member-kicked"), payload.capture());
    assertThat(JsonMapper.builder().build().writeValueAsString(payload.getValue()))
        .isEqualTo("{\"userId\":\"" + TARGET + "\"}");
  }
}
