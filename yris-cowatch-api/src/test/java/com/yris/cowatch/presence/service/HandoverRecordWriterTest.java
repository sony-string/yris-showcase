package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.presence.dto.HandoverRecord;
import com.yris.cowatch.presence.repository.HostHandoverRepository;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HandoverRecordWriterTest {

  private static final String ROOM = "r_00000000000070008000000000000101";
  private static final UUID ROOM_UID = UUID.fromString("00000000-0000-7000-8000-000000000101");
  private static final UUID PREVIOUS = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID NEW = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final Instant AT = Instant.parse("2026-09-30T00:20:00Z");

  private final HostHandoverRepository handovers = mock(HostHandoverRepository.class);
  private final HandoverRecordWriter writer = new HandoverRecordWriter(handovers);

  @Test
  @DisplayName("종류는 HANDOVER이고 기록 클래스로 보류 목록을 되읽는다")
  void declaresType() {
    assertThat(writer.type()).isEqualTo("HANDOVER");
    assertThat(writer.recordType()).isEqualTo(HandoverRecord.class);
  }

  @Test
  @DisplayName("방 ID를 방 UUID로 되돌려 기록 값 그대로 쓰고, 한 행을 건드렸으면 ERROR가 없다")
  void writesWithRoomUid() {
    when(handovers.insert(ROOM_UID, PREVIOUS, NEW, 1, "GRACE_EXPIRED", AT)).thenReturn(1);

    try (CapturedLogs logs = CapturedLogs.of(HandoverRecordWriter.class)) {
      writer.write(new HandoverRecord(ROOM, PREVIOUS, NEW, 1, "GRACE_EXPIRED", AT));

      assertThat(logs.errors()).isEmpty();
    }
    verify(handovers).insert(ROOM_UID, PREVIOUS, NEW, 1, "GRACE_EXPIRED", AT);
  }

  @Test
  @DisplayName("건드린 행이 없으면(방 행 없음) ERROR 한 줄을 남기고 예외 없이 버린다")
  void dropsWhenRoomRowMissing() {
    when(handovers.insert(any(), any(), any(), anyLong(), any(), any())).thenReturn(0);

    try (CapturedLogs logs = CapturedLogs.of(HandoverRecordWriter.class)) {
      writer.write(new HandoverRecord(ROOM, PREVIOUS, NEW, 1, "GRACE_EXPIRED", AT));

      assertThat(logs.errors()).hasSize(1);
    }
  }

  @Test
  @DisplayName("방 ID 형식이 아니면 쓰지 않고 ERROR 한 줄을 남긴다")
  void dropsMalformedRoomId() {
    try (CapturedLogs logs = CapturedLogs.of(HandoverRecordWriter.class)) {
      writer.write(new HandoverRecord("not-a-room", PREVIOUS, NEW, 1, "GRACE_EXPIRED", AT));

      assertThat(logs.errors()).hasSize(1);
    }
    verifyNoInteractions(handovers);
  }
}
