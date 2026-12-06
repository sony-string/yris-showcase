package com.yris.cowatch.room.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.room.repository.RoomRowRepository;
import com.yris.cowatch.testsupport.CapturedLogs;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 강퇴 기록 작성기가 쓸 곳이 없을 때 — 버리고 ERROR를 남기되 던지지 않는다(다시 시도해도 생기지 않는다). */
class KickRecordWriterTest {

  private static final UUID ROOM_UID = UUID.fromString("00000000-0000-7000-8000-000000000101");
  private static final String ROOM = RoomIds.of(ROOM_UID);
  private static final UUID TARGET = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final Instant AT = Instant.parse("2026-09-30T01:00:00.123Z");

  private final RoomRowRepository rows = mock(RoomRowRepository.class);
  private final KickRecordWriter writer = new KickRecordWriter(rows);

  @Test
  @DisplayName("방 행이 있으면 방 UUID로 강퇴 칸을 쓰고 ERROR를 남기지 않는다")
  void writesKick() {
    when(rows.kickParticipation(ROOM_UID, TARGET, HOST, AT)).thenReturn(1);

    try (CapturedLogs logs = CapturedLogs.of(KickRecordWriter.class)) {
      writer.write(new KickRecord(ROOM, TARGET, HOST, AT));

      assertThat(logs.errors()).isEmpty();
    }
    verify(rows).kickParticipation(ROOM_UID, TARGET, HOST, AT);
  }

  @Test
  @DisplayName("형식이 틀린 방 ID는 저장소를 부르지 않고 ERROR만 남기며 던지지 않는다")
  void dropsMalformedRoomId() {
    try (CapturedLogs logs = CapturedLogs.of(KickRecordWriter.class)) {
      assertThatCode(() -> writer.write(new KickRecord("abc", TARGET, HOST, AT)))
          .doesNotThrowAnyException();

      assertThat(logs.errors())
          .containsExactly("kick record dropped — room row missing roomId=abc");
    }
    verifyNoInteractions(rows);
  }

  @Test
  @DisplayName("쓴 행이 0이면(방 행 없음) ERROR만 남기고 던지지 않는다")
  void dropsWhenNoRowWritten() {
    when(rows.kickParticipation(ROOM_UID, TARGET, HOST, AT)).thenReturn(0);

    try (CapturedLogs logs = CapturedLogs.of(KickRecordWriter.class)) {
      assertThatCode(() -> writer.write(new KickRecord(ROOM, TARGET, HOST, AT)))
          .doesNotThrowAnyException();

      assertThat(logs.errors())
          .containsExactly("kick record dropped — room row missing roomId=" + ROOM);
    }
  }
}
