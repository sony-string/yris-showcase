package com.yris.cowatch.guest.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.profile.GuestAccessLedger.GuestAccess;
import com.yris.cowatch.guest.repository.GuestAccessMarkRepository;
import com.yris.cowatch.guest.repository.GuestAccessRow;
import com.yris.cowatch.guest.repository.GuestRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.transaction.PlatformTransactionManager;

/** 비회원 접속 기록부 — 같은 접속은 창 안에 한 번, 표지를 못 걸면 기록하는 쪽, 칸 다듬기. */
class GuestAccessServiceTest {

  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000aa");
  private static final Instant AT = Instant.parse("2026-10-29T00:00:00Z");

  private final GuestRepository guests = mock(GuestRepository.class);
  private final GuestAccessMarkRepository marks = mock(GuestAccessMarkRepository.class);
  private final GuestAccessService service =
      new GuestAccessService(guests, marks, mock(PlatformTransactionManager.class));

  private static GuestAccess join(String roomId, String userAgent) {
    return new GuestAccess(GUEST, GuestAccess.Kind.JOIN, roomId, "203.0.113.7", userAgent, AT);
  }

  @Test
  @DisplayName("창 안에 이미 표지가 있으면 기록도 마지막 이용 올리기도 하지 않는다")
  void skipsRepeatedAccess() {
    when(marks.markFirst(any(), anyString(), any(), any(), any())).thenReturn(false);

    service.record(join("r_" + "0".repeat(32), "ua"));

    verifyNoInteractions(guests);
  }

  @Test
  @DisplayName("표지를 건 뒤 기록을 쓰지 못하면 그 표지를 지우고 실패를 그대로 던진다")
  void clearsMarkWhenWriteFails() {
    String room = "r_" + "0".repeat(32);
    when(marks.markFirst(any(), anyString(), any(), any(), any())).thenReturn(true);
    doThrow(new QueryTimeoutException("db down")).when(guests).insertAccess(any());

    assertThatThrownBy(() -> service.record(join(room, "ua")))
        .isInstanceOf(QueryTimeoutException.class);

    verify(marks).clear(GUEST, "JOIN", room, "203.0.113.7");
  }

  @Test
  @DisplayName("표지를 걸지 못하면(Redis 장애) 기록하는 쪽으로 넘어간다")
  void recordsWhenMarkUnavailable() {
    when(marks.markFirst(any(), anyString(), any(), any(), any()))
        .thenThrow(new RedisConnectionFailureException("down"));

    service.record(join("r_" + "0".repeat(32), "ua"));

    verify(guests).touch(GUEST, AT);
    verify(guests).insertAccess(any());
  }

  @Test
  @DisplayName("꼴이 틀린 방 ID는 비우고 User-Agent는 256자로 자르며, 표지도 비운 방 ID로 건다")
  void normalizesColumns() {
    when(marks.markFirst(any(), anyString(), any(), any(), any())).thenReturn(true);

    service.record(join("not-a-room", "u".repeat(300)));

    ArgumentCaptor<GuestAccessRow> row = ArgumentCaptor.forClass(GuestAccessRow.class);
    verify(guests).insertAccess(row.capture());
    assertThat(row.getValue().roomId()).isNull();
    assertThat(row.getValue().userAgent()).hasSize(256);
    verify(marks).markFirst(eq(GUEST), eq("JOIN"), isNull(), eq("203.0.113.7"), any());
  }
}
