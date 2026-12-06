package com.yris.cowatch.room.service;

import static com.yris.cowatch.room.service.RoomFixtures.GUEST;
import static com.yris.cowatch.room.service.RoomFixtures.HOST;
import static com.yris.cowatch.room.service.RoomFixtures.ROOM;
import static com.yris.cowatch.room.service.RoomFixtures.endedRow;
import static com.yris.cowatch.room.service.RoomFixtures.openState;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomAuditResult;
import com.yris.cowatch.common.room.RoomAuditStatus;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * 방 접근 권한의 판정 분기 — 감사 결과·방 찾기 결과마다 어떤 거부를 내는지. Redis 스크립트 자체는 저장소 테스트가 본다.
 */
class RoomAccessImplTest {

  private final RoomLookup lookup = mock(RoomLookup.class);
  private final RoomRedisRepository redis = mock(RoomRedisRepository.class);
  private final SnapshotAssembler snapshots = mock(SnapshotAssembler.class);
  private final RoomAccessImpl access = new RoomAccessImpl(lookup, redis, snapshots);

  private static RoomAuditResult live(Set<UUID> kicked, Set<UUID> nonMembers) {
    return new RoomAuditResult(RoomAuditStatus.LIVE, kicked, nonMembers);
  }

  private static final RoomAuditResult ABSENT =
      new RoomAuditResult(RoomAuditStatus.ABSENT, Set.of(), Set.of());

  @Nested
  @DisplayName("requireMember")
  class RequireMember {

    @Test
    @DisplayName("열린 방의 참여자는 감사 한 번으로 통과하고 방 찾기를 부르지 않는다")
    void passesMemberWithOneAudit() {
      when(redis.audit(ROOM, Set.of(GUEST))).thenReturn(live(Set.of(), Set.of()));

      assertThatCode(() -> access.requireMember(ROOM, GUEST)).doesNotThrowAnyException();

      verify(redis, times(1)).audit(ROOM, Set.of(GUEST));
      verifyNoInteractions(lookup);
    }

    @Test
    @DisplayName("강퇴 set에 있으면 kicked, 참여자가 아니면 not-a-member다")
    void rejectsKickedAndOutsider() {
      when(redis.audit(ROOM, Set.of(GUEST))).thenReturn(live(Set.of(GUEST), Set.of()));
      assertRejected(() -> access.requireMember(ROOM, GUEST), RoomErrorCode.KICKED);

      when(redis.audit(ROOM, Set.of(GUEST))).thenReturn(live(Set.of(), Set.of(GUEST)));
      assertRejected(() -> access.requireMember(ROOM, GUEST), RoomErrorCode.NOT_A_MEMBER);
    }

    @Test
    @DisplayName("형식이 틀린 방 ID는 Redis·방 찾기 없이 room-not-found다")
    void rejectsMalformedIdWithoutLookups() {
      assertRejected(() -> access.requireMember("abc", GUEST), RoomErrorCode.ROOM_NOT_FOUND);

      verifyNoInteractions(redis, lookup);
    }

    @Test
    @DisplayName("Redis에 없는 방은 방 찾기가 비면 room-not-found, 끝난 방이면 room-ended다")
    void usesLookupWhenAbsent() {
      when(redis.audit(ROOM, Set.of(GUEST))).thenReturn(ABSENT);

      when(lookup.find(ROOM, "access")).thenReturn(Optional.empty());
      assertRejected(() -> access.requireMember(ROOM, GUEST), RoomErrorCode.ROOM_NOT_FOUND);

      when(lookup.find(ROOM, "access"))
          .thenReturn(Optional.of(new RoomView.Ended(endedRow("EMPTY_TIMEOUT"))));
      assertRejected(() -> access.requireMember(ROOM, GUEST), RoomErrorCode.ROOM_ENDED);
    }

    @Test
    @DisplayName("Redis에 없던 열린 방은 되살린 뒤 감사를 한 번 더 본다")
    void auditsAgainAfterRestore() {
      when(redis.audit(ROOM, Set.of(GUEST))).thenReturn(ABSENT, live(Set.of(), Set.of()));
      when(lookup.find(ROOM, "access"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));

      assertThatCode(() -> access.requireMember(ROOM, GUEST)).doesNotThrowAnyException();

      verify(redis, times(2)).audit(ROOM, Set.of(GUEST));
    }

    @Test
    @DisplayName("되살린 직후 다시 비어 있으면(그 사이 끝남) room-ended다")
    void endedRightAfterRestore() {
      when(redis.audit(ROOM, Set.of(GUEST))).thenReturn(ABSENT, ABSENT);
      when(lookup.find(ROOM, "access"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));

      assertRejected(() -> access.requireMember(ROOM, GUEST), RoomErrorCode.ROOM_ENDED);
    }
  }

  @Nested
  @DisplayName("requireHost")
  class RequireHost {

    @Test
    @DisplayName("방장이 아니면 not-host, 기대 버전이 다르면 host-version-stale에 지금 버전을 싣는다")
    void rejectsByCase() {
      when(lookup.find(ROOM, "access"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 1))));

      assertRejected(() -> access.requireHost(ROOM, GUEST, 1), RoomErrorCode.NOT_HOST);
      assertThatThrownBy(() -> access.requireHost(ROOM, HOST, 0))
          .isInstanceOfSatisfying(
              RoomAccessException.class,
              e -> {
                assertThat(e.errorCode()).isEqualTo(RoomErrorCode.HOST_VERSION_STALE);
                assertThat(e.extensions()).containsEntry("currentHostVersion", 1L);
              });
      assertThatCode(() -> access.requireHost(ROOM, HOST, 1)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("끝난 방은 room-ended, 없는 방은 room-not-found다")
    void rejectsEndedAndUnknown() {
      when(lookup.find(ROOM, "access"))
          .thenReturn(Optional.of(new RoomView.Ended(endedRow("EMPTY_TIMEOUT"))));
      assertRejected(() -> access.requireHost(ROOM, HOST), RoomErrorCode.ROOM_ENDED);

      when(lookup.find(ROOM, "access")).thenReturn(Optional.empty());
      assertRejected(() -> access.requireHost(ROOM, HOST), RoomErrorCode.ROOM_NOT_FOUND);
    }
  }

  @Nested
  @DisplayName("find")
  class Find {

    @Test
    @DisplayName("열린 방은 받는 사람 없이 조립하고, 끝난 방은 방 행으로 조립한다")
    void assemblesByView() {
      when(snapshots.open(any(), any())).thenReturn(mock(RoomSnapshot.class));
      when(snapshots.ended(any())).thenReturn(mock(RoomSnapshot.class));
      when(lookup.find(ROOM, "access"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));
      access.find(ROOM);
      verify(snapshots).open(openState(HOST, 0), null);

      when(lookup.find(ROOM, "access"))
          .thenReturn(Optional.of(new RoomView.Ended(endedRow("EMPTY_TIMEOUT"))));
      access.find(ROOM);
      verify(snapshots).ended(endedRow("EMPTY_TIMEOUT"));
    }

    @Test
    @DisplayName("방 찾기가 비면 빈 값이고 조립하지 않는다")
    void emptyWhenUnknown() {
      when(lookup.find(anyString(), any())).thenReturn(Optional.empty());

      assertThat(access.find(ROOM)).isEmpty();
      verify(snapshots, never()).open(any(), any());
    }
  }

  private static void assertRejected(ThrowingCallable call, RoomErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            RoomAccessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }
}
