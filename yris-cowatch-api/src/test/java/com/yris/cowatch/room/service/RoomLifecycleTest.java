package com.yris.cowatch.room.service;

import static com.yris.cowatch.room.service.RoomFixtures.GUEST;
import static com.yris.cowatch.room.service.RoomFixtures.HOST;
import static com.yris.cowatch.room.service.RoomFixtures.OTHER;
import static com.yris.cowatch.room.service.RoomFixtures.ROOM;
import static com.yris.cowatch.room.service.RoomFixtures.ROOM_UID;
import static com.yris.cowatch.room.service.RoomFixtures.endedRow;
import static com.yris.cowatch.room.service.RoomFixtures.liveRow;
import static com.yris.cowatch.room.service.RoomFixtures.openState;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.event.RoomEnded;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.room.dto.interdomain.result.HostChangeResult;
import com.yris.cowatch.room.repository.HostScriptResult;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.room.repository.RoomRowRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 방 쓰기 포트의 판정 분기 — RDS 먼저·스크립트·사건의 순서와 교체 보정의 갈래. 스크립트와 SQL 자체는 저장소·통합 테스트가 본다.
 */
class RoomLifecycleTest {

  private static final Instant NOW = Instant.parse("2026-09-30T01:00:00Z");

  private final RoomRowRepository rows = mock(RoomRowRepository.class);
  private final RoomWriter writer = mock(RoomWriter.class);
  private final RoomRedisRepository redis = mock(RoomRedisRepository.class);
  private final RoomLookup lookup = mock(RoomLookup.class);
  private final RoomRestorer restorer = mock(RoomRestorer.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final RoomLifecycle lifecycle =
      new RoomLifecycle(
          rows, writer, redis, lookup, restorer, events, Clock.fixed(NOW, ZoneOffset.UTC));

  private static HostScriptResult script(HostScriptResult.Outcome outcome, long version) {
    return new HostScriptResult(outcome, GUEST, version);
  }

  @Nested
  @DisplayName("종료")
  class End {

    @Test
    @DisplayName("RDS를 끝낸 뒤 방 행을 다시 읽어 종료 스크립트를 돌리고, RDS에 남은 사유와 스크립트가 방 상태를 지웠는지를 사건에 실어 낸다")
    void endsDatabaseFirst() {
      when(rows.find(ROOM_UID)).thenReturn(Optional.of(endedRow("EPISODE_COMPLETED")));
      when(redis.end(ROOM, 17, RoomVisibility.PUBLIC)).thenReturn(true);

      assertThat(lifecycle.end(ROOM, "EMPTY_TIMEOUT")).isTrue();

      InOrder order = inOrder(rows, redis, events);
      order.verify(rows).endIfLive(ROOM_UID, "EMPTY_TIMEOUT", NOW);
      order.verify(rows).find(ROOM_UID);
      order.verify(redis).end(ROOM, 17, RoomVisibility.PUBLIC);
      order.verify(events).publishEvent(new RoomEnded(ROOM, "EPISODE_COMPLETED", NOW, true, false));
    }

    @Test
    @DisplayName("모르는 사유는 아무것도 건드리지 않고 IllegalArgumentException, 형식이 틀린 방 ID는 room-not-found다")
    void rejectsBeforeWriting() {
      assertThatThrownBy(() -> lifecycle.end(ROOM, "BORED"))
          .isInstanceOf(IllegalArgumentException.class);
      assertRejected(() -> lifecycle.end("abc", "EMPTY_TIMEOUT"), RoomErrorCode.ROOM_NOT_FOUND);

      verifyNoInteractions(rows, redis, events);
    }
  }

  @Nested
  @DisplayName("방장 교체")
  class ChangeHost {

    @BeforeEach
    void openRoomWithGuest() {
      when(lookup.find(ROOM, "lifecycle"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));
      when(redis.isMember(ROOM, GUEST)).thenReturn(true);
    }

    @Test
    @DisplayName("끝난 방은 room-ended, 참여자가 아니거나 강퇴된 대상은 not-a-member이고 RDS를 건드리지 않는다")
    void rejectsBeforeDatabase() {
      when(redis.isMember(ROOM, OTHER)).thenReturn(false);
      assertRejected(
          () -> lifecycle.changeHost(ROOM, OTHER, "GRACE_EXPIRED", 0), RoomErrorCode.NOT_A_MEMBER);

      when(redis.isKicked(ROOM, GUEST)).thenReturn(true);
      assertRejected(
          () -> lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0), RoomErrorCode.NOT_A_MEMBER);

      when(lookup.find(ROOM, "lifecycle"))
          .thenReturn(Optional.of(new RoomView.Ended(endedRow("EMPTY_TIMEOUT"))));
      assertRejected(
          () -> lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0), RoomErrorCode.ROOM_ENDED);

      verify(writer, never()).changeHost(any(), any(), anyLong(), any(), anyBoolean());
      verifyNoInteractions(events);
    }

    @Test
    @DisplayName("다른 방 방장을 피하는 교체는 대상이 다른 열린 방의 방장이면 스크립트·사건 없이 HOST_ELSEWHERE를 돌려준다")
    void refusesHostOfAnotherRoom() {
      when(writer.changeHost(ROOM_UID, GUEST, 0, NOW, false))
          .thenReturn(HostUpdate.of(HostUpdate.Outcome.HOST_ELSEWHERE));

      HostChangeResult result =
          lifecycle.changeHostUnlessHostingElsewhere(ROOM, GUEST, "GRACE_EXPIRED", 0);

      assertThat(result).isEqualTo(HostChangeResult.hostElsewhere());
      verify(redis, never()).changeHost(any(), any(), anyLong());
      verify(rows, never()).find(any());
      verifyNoInteractions(events, restorer);
    }

    @Test
    @DisplayName("다른 방 방장을 피하는 교체의 강퇴 보정에서 대상이 다른 방의 방장이면 보정 0행과 같게 RDS의 지금 값으로 스크립트만 돌린다")
    void correctionRefusedForHostOfAnotherRoom() {
      when(writer.changeHost(ROOM_UID, GUEST, 0, NOW, false))
          .thenReturn(HostUpdate.of(HostUpdate.Outcome.UNCHANGED));
      when(rows.find(ROOM_UID)).thenReturn(Optional.of(liveRow(OTHER, 1)));
      when(redis.changeHost(ROOM, OTHER, 1))
          .thenReturn(new HostScriptResult(HostScriptResult.Outcome.NOT_MEMBER, HOST, 0));
      when(writer.changeHost(ROOM_UID, GUEST, 1, NOW, false))
          .thenReturn(HostUpdate.of(HostUpdate.Outcome.HOST_ELSEWHERE));

      assertRejected(
          () -> lifecycle.changeHostUnlessHostingElsewhere(ROOM, GUEST, "GRACE_EXPIRED", 0),
          RoomErrorCode.NOT_A_MEMBER);

      verify(writer, times(2)).changeHost(any(), any(), anyLong(), any(), anyBoolean());
      verify(redis, times(2)).changeHost(ROOM, OTHER, 1);
      verifyNoInteractions(events);
    }

    @Test
    @DisplayName("그냥 교체는 대상이 다른 열린 방의 방장인지 보지 않게 쓰기에 넘기고, 피하는 교체는 보게 넘긴다")
    void passesWhetherHostElsewhereIsAllowed() {
      when(writer.changeHost(eq(ROOM_UID), eq(GUEST), eq(0L), eq(NOW), anyBoolean()))
          .thenReturn(HostUpdate.changed(1));
      when(redis.changeHost(ROOM, GUEST, 1))
          .thenReturn(script(HostScriptResult.Outcome.CHANGED, 1));

      lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0);
      lifecycle.changeHostUnlessHostingElsewhere(ROOM, GUEST, "GRACE_EXPIRED", 0);

      InOrder order = inOrder(writer);
      order.verify(writer).changeHost(ROOM_UID, GUEST, 0, NOW, true);
      order.verify(writer).changeHost(ROOM_UID, GUEST, 0, NOW, false);
    }

    @Test
    @DisplayName(
        "RDS 방장 버전이 기대값 그대로면 정렬하지 않고, 앞서 있으면 RDS 방장으로 스크립트를 돌려 사건을 내며, RDS 방장이 강퇴됐으면 맞추지 않는다")
    void alignsOnlyWhenDatabaseIsAhead() {
      when(rows.find(ROOM_UID)).thenReturn(Optional.of(liveRow(HOST, 0)));
      assertThat(lifecycle.alignHostIfAhead(ROOM, 0)).isEmpty();
      verify(redis, never()).changeHost(any(), any(), anyLong());

      when(rows.find(ROOM_UID)).thenReturn(Optional.of(liveRow(GUEST, 1)));
      when(redis.changeHost(ROOM, GUEST, 1))
          .thenReturn(script(HostScriptResult.Outcome.CHANGED, 1));
      assertThat(lifecycle.alignHostIfAhead(ROOM, 0))
          .contains(new HostChangeResult(HostChangeResult.Outcome.CHANGED, GUEST, 1));
      verify(events).publishEvent(new HostChanged(ROOM, GUEST, 1, "GRACE_EXPIRED", NOW));

      when(rows.find(ROOM_UID)).thenReturn(Optional.of(liveRow(OTHER, 2)));
      when(redis.changeHost(ROOM, OTHER, 2))
          .thenReturn(new HostScriptResult(HostScriptResult.Outcome.NOT_MEMBER, HOST, 0));
      assertThat(lifecycle.alignHostIfAhead(ROOM, 0)).isEmpty();

      when(rows.find(ROOM_UID)).thenReturn(Optional.of(endedRow("EMPTY_TIMEOUT")));
      assertRejected(() -> lifecycle.alignHostIfAhead(ROOM, 0), RoomErrorCode.ROOM_ENDED);
    }

    @Test
    @DisplayName("후보 거르기는 방 ID를 RDS 방 UUID로 바꿔 한 번 묻는다")
    void asksHostsElsewhereOnce() {
      when(rows.liveHostsAmong(ROOM_UID, List.of(GUEST, OTHER))).thenReturn(Set.of(OTHER));

      assertThat(lifecycle.hostsElsewhere(ROOM, List.of(GUEST, OTHER))).containsExactly(OTHER);
      assertRejected(
          () -> lifecycle.hostsElsewhere("r_XYZ", List.of(GUEST)), RoomErrorCode.ROOM_NOT_FOUND);
    }

    @Test
    @DisplayName("조건부 UPDATE가 행을 바꾸면 새 버전으로 스크립트를 돌리고 CHANGED와 사건을 낸다")
    void changesWhenUpdated() {
      when(writer.changeHost(ROOM_UID, GUEST, 0, NOW, true)).thenReturn(HostUpdate.changed(1));
      when(redis.changeHost(ROOM, GUEST, 1))
          .thenReturn(script(HostScriptResult.Outcome.CHANGED, 1));

      HostChangeResult result = lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0);

      assertThat(result)
          .isEqualTo(new HostChangeResult(HostChangeResult.Outcome.CHANGED, GUEST, 1));
      verify(events).publishEvent(new HostChanged(ROOM, GUEST, 1, "GRACE_EXPIRED", NOW));
    }

    @Test
    @DisplayName("조건부 UPDATE가 0행이면 RDS의 지금 방장·버전으로 스크립트만 돌려 SAME을 낸다")
    void followsDatabaseWhenNotUpdated() {
      when(writer.changeHost(ROOM_UID, GUEST, 0, NOW, true))
          .thenReturn(HostUpdate.of(HostUpdate.Outcome.UNCHANGED));
      when(rows.find(ROOM_UID)).thenReturn(Optional.of(liveRow(GUEST, 1)));
      when(redis.changeHost(ROOM, GUEST, 1)).thenReturn(script(HostScriptResult.Outcome.SAME, 1));

      HostChangeResult result = lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0);

      assertThat(result.outcome()).isEqualTo(HostChangeResult.Outcome.SAME);
      verify(writer, times(1)).changeHost(any(), any(), anyLong(), any(), anyBoolean());
    }

    @Test
    @DisplayName("RDS 방장이 강퇴돼 스크립트가 NOT_MEMBER면 RDS 버전을 기대값으로 한 번 더 교체해 이번 대상으로 덮는다")
    void correctsKickedCommittedHost() {
      when(writer.changeHost(ROOM_UID, GUEST, 0, NOW, true))
          .thenReturn(HostUpdate.of(HostUpdate.Outcome.UNCHANGED));
      when(rows.find(ROOM_UID)).thenReturn(Optional.of(liveRow(OTHER, 1)));
      when(redis.changeHost(ROOM, OTHER, 1))
          .thenReturn(new HostScriptResult(HostScriptResult.Outcome.NOT_MEMBER, HOST, 0));
      when(writer.changeHost(ROOM_UID, GUEST, 1, NOW, true)).thenReturn(HostUpdate.changed(2));
      when(redis.changeHost(ROOM, GUEST, 2))
          .thenReturn(script(HostScriptResult.Outcome.CHANGED, 2));

      HostChangeResult result = lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0);

      assertThat(result)
          .isEqualTo(new HostChangeResult(HostChangeResult.Outcome.CHANGED, GUEST, 2));
    }

    @Test
    @DisplayName("보정 UPDATE도 0행이고 RDS 방장이 또 참여자가 아니면 not-a-member이고 세 번째 UPDATE와 사건은 없다")
    void stopsAfterSecondAttempt() {
      when(writer.changeHost(any(), any(), anyLong(), any(), anyBoolean()))
          .thenReturn(HostUpdate.of(HostUpdate.Outcome.UNCHANGED));
      when(rows.find(ROOM_UID)).thenReturn(Optional.of(liveRow(OTHER, 1)));
      when(redis.changeHost(ROOM, OTHER, 1))
          .thenReturn(new HostScriptResult(HostScriptResult.Outcome.NOT_MEMBER, HOST, 0));

      assertRejected(
          () -> lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0), RoomErrorCode.NOT_A_MEMBER);

      verify(writer, times(2)).changeHost(any(), any(), anyLong(), any(), anyBoolean());
      verifyNoInteractions(events);
    }

    @Test
    @DisplayName("스크립트가 방 상태 없음이면 RDS에서 되살린 뒤 한 번 더 돌리고, 또 없으면 room-ended다")
    void restoresOnAbsent() {
      when(writer.changeHost(ROOM_UID, GUEST, 0, NOW, true)).thenReturn(HostUpdate.changed(1));
      when(rows.find(ROOM_UID)).thenReturn(Optional.of(liveRow(GUEST, 1)));
      when(redis.changeHost(ROOM, GUEST, 1))
          .thenReturn(
              script(HostScriptResult.Outcome.ABSENT, 0),
              script(HostScriptResult.Outcome.CHANGED, 1));

      assertThat(lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0).hostVersion()).isEqualTo(1);
      verify(restorer).restore(liveRow(GUEST, 1), "lifecycle");

      when(redis.changeHost(ROOM, GUEST, 1)).thenReturn(script(HostScriptResult.Outcome.ABSENT, 0));
      assertRejected(
          () -> lifecycle.changeHost(ROOM, GUEST, "GRACE_EXPIRED", 0), RoomErrorCode.ROOM_ENDED);
    }
  }

  private static void assertRejected(ThrowingCallable call, RoomErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            RoomAccessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }
}
