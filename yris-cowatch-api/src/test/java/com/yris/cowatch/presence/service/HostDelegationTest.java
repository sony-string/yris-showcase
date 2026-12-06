package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.HostChanged;
import com.yris.cowatch.common.record.RoomRecordSubmitter;
import com.yris.cowatch.common.room.RoomAccess;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.presence.PresenceTestProperties;
import com.yris.cowatch.presence.dto.HandoverRecord;
import com.yris.cowatch.presence.repository.Candidate;
import com.yris.cowatch.presence.repository.CandidateRead;
import com.yris.cowatch.presence.repository.HandoverResult;
import com.yris.cowatch.presence.repository.PresenceRedisRepository;
import com.yris.cowatch.room.dto.interdomain.result.HostChangeResult;
import com.yris.cowatch.room.service.RoomLifecycle;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisSystemException;

/** 위임 처리기 — 후보 순서·같은 점수 섞기·시도 상한·방장 교체 결과 매핑·기록 조건·위임 완료 호출. 저장소·방 도메인은 대역, 시계·난수는 고정이다. */
class HostDelegationTest {

  private static final String R1 = "r_00000000000070008000000000000101";
  private static final UUID U1 = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final UUID U2 = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final UUID U3 = UUID.fromString("00000000-0000-7000-8000-000000000003");
  private static final UUID U4 = UUID.fromString("00000000-0000-7000-8000-000000000004");
  private static final UUID U5 = UUID.fromString("00000000-0000-7000-8000-000000000005");
  private static final Instant T = Instant.parse("2026-09-30T12:01:05Z");

  /** 두 사람 동점에서 입장 순서를 그대로 두는 시드. */
  private static final long KEEP_SEED = 7;

  /** 두 사람 동점에서 순서를 바꾸는 시드 — 네 사람 동점이면 U5·U3·U4·U2 순. */
  private static final long SWAP_SEED = 7920;

  private final PresenceRedisRepository repository = mock(PresenceRedisRepository.class);
  private final RoomLifecycle lifecycle = mock(RoomLifecycle.class);
  private final RoomAccess rooms = mock(RoomAccess.class);
  private final RoomRecordSubmitter records = mock(RoomRecordSubmitter.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  private HostDelegation delegation(long seed) {
    return new HostDelegation(
        repository,
        lifecycle,
        rooms,
        records,
        new PresenceMetrics(meters),
        PresenceTestProperties.defaults(),
        new Random(seed),
        events,
        Clock.fixed(T, ZoneOffset.UTC));
  }

  private HostDelegation delegation() {
    return delegation(KEEP_SEED);
  }

  private static GraceExpiry expiry() {
    return new GraceExpiry(R1, U1, 0, null);
  }

  private static Candidate candidate(UUID userId, long score) {
    return new Candidate(userId, score);
  }

  private void candidates(UUID resolveTo, boolean resolveToConnected, Candidate... list) {
    when(repository.candidates(R1, U1, resolveTo))
        .thenReturn(new CandidateRead(false, 0, resolveToConnected, List.of(list)));
  }

  private void changes(UUID candidate, UUID host, long version) {
    when(lifecycle.changeHostUnlessHostingElsewhere(R1, candidate, "GRACE_EXPIRED", 0))
        .thenReturn(new HostChangeResult(HostChangeResult.Outcome.CHANGED, host, version));
  }

  private void refuses(UUID candidate, RoomErrorCode code) {
    when(lifecycle.changeHostUnlessHostingElsewhere(R1, candidate, "GRACE_EXPIRED", 0))
        .thenThrow(new RoomAccessException(code));
  }

  private void completes(long absentHostConnections, boolean graceStarted) {
    when(repository.handoverComplete(eq(R1), eq(U1), eq(0L), any()))
        .thenReturn(new HandoverResult(absentHostConnections, graceStarted));
  }

  private double counter(String name, String... tags) {
    var counter = meters.find(name).tags(tags).counter();
    return counter == null ? 0 : counter.count();
  }

  @Nested
  @DisplayName("후보 순서")
  class Order {

    @Test
    @DisplayName("입장이 가장 이른 접속자에게 유예 시작 버전을 기대값으로 한 번 넘기고, 기록을 먼저 제출한 뒤 위임 완료를 불러 DELEGATED다")
    void delegatesToEarliestJoiner() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      changes(U2, U2, 1);
      completes(0, false);

      DelegationOutcome outcome = delegation().onGraceExpired(expiry());

      assertThat(outcome).isEqualTo(DelegationOutcome.DELEGATED);
      verify(lifecycle, times(1))
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
      InOrder order = inOrder(lifecycle, records, repository);
      order.verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0);
      order.verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
      order.verify(repository).handoverComplete(R1, U1, 0, T);
    }

    @Test
    @DisplayName("입장이 더 이른 사람이 접속해 있지 않으면(후보 목록에 없음) 다음 접속자에게 넘기고 그 사람은 부르지 않는다")
    void skipsDisconnectedEarlierJoiner() {
      candidates(null, false, candidate(U3, 10));
      changes(U3, U3, 1);
      completes(0, false);

      delegation().onGraceExpired(expiry());

      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U3, "GRACE_EXPIRED", 0);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U2), anyString(), anyLong());
    }

    @Test
    @DisplayName("입장 점수가 같은 두 사람은 난수로 섞어, 순서를 두는 시드면 U2에게 넘긴다")
    void breaksTieWithKeepSeed() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 5));
      changes(U2, U2, 1);
      completes(0, false);

      delegation(KEEP_SEED).onGraceExpired(expiry());

      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U3), anyString(), anyLong());
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U5), anyString(), anyLong());
    }

    @Test
    @DisplayName("입장 점수가 같은 두 사람은 난수로 섞어, 순서를 바꾸는 시드면 U3에게 넘긴다")
    void breaksTieWithSwapSeed() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 5));
      changes(U3, U3, 1);
      completes(0, false);

      delegation(SWAP_SEED).onGraceExpired(expiry());

      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U3, "GRACE_EXPIRED", 0);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U2), anyString(), anyLong());
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U5), anyString(), anyLong());
    }

    @Test
    @DisplayName("동점 묶음이 시도 상한보다 커도 넷 모두를 섞어 섞은 순서의 첫 사람에게 넘긴다")
    void shufflesWholeTieGroup() {
      candidates(
          null, false, candidate(U2, 5), candidate(U3, 5), candidate(U4, 5), candidate(U5, 5));
      changes(U5, U5, 1);
      completes(0, false);

      delegation(SWAP_SEED).onGraceExpired(expiry());

      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U5, "GRACE_EXPIRED", 0);
      verify(lifecycle, times(1))
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
    }

    @Test
    @DisplayName("보류 해소 대상이 접속해 있으면 입장이 늦어도 그를 첫 후보로 둔다")
    void triesResolveTargetFirst() {
      candidates(U3, true, candidate(U2, 5));
      changes(U3, U3, 1);
      completes(0, false);

      delegation().onGraceExpired(new GraceExpiry(R1, U1, 0, U3));

      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U3, "GRACE_EXPIRED", 0);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U2), anyString(), anyLong());
    }

    @Test
    @DisplayName("보류 해소 대상이 끊겼거나 강퇴돼 입장 순서에 없으면 그를 건너뛰고 입장 순 후보에게 넘긴다")
    void skipsUnavailableResolveTarget() {
      candidates(U3, false, candidate(U2, 5));
      changes(U2, U2, 1);
      completes(0, false);

      delegation().onGraceExpired(new GraceExpiry(R1, U1, 0, U3));

      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U3), anyString(), anyLong());
    }

    @Test
    @DisplayName("보류 해소 대상이 끊기고 다른 접속자도 없으면 NO_CANDIDATE다")
    void noCandidateWhenResolveTargetGone() {
      candidates(U3, false);

      assertThat(delegation().onGraceExpired(new GraceExpiry(R1, U1, 0, U3)))
          .isEqualTo(DelegationOutcome.NO_CANDIDATE);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
    }
  }

  @Nested
  @DisplayName("다른 방 방장 뒤로 미루기")
  class OtherRoomHosts {

    private void hostsElsewhere(List<UUID> asked, Set<UUID> elsewhere) {
      when(lifecycle.hostsElsewhere(R1, asked)).thenReturn(elsewhere);
    }

    private void changesAnyway(UUID candidate) {
      when(lifecycle.changeHost(R1, candidate, "GRACE_EXPIRED", 0))
          .thenReturn(new HostChangeResult(HostChangeResult.Outcome.CHANGED, candidate, 1));
    }

    private void verifyNoChange() {
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
      verify(lifecycle, never()).changeHost(anyString(), any(), anyString(), anyLong());
    }

    @Test
    @DisplayName("다른 열린 방의 방장은 맨 뒤로 미루고 그 뒤의 다른 후보에게 먼저 넘긴다")
    void defersHostOfAnotherRoom() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      hostsElsewhere(List.of(U2, U3), Set.of(U2));
      changes(U3, U3, 1);
      completes(0, false);

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

        assertThat(logs.events().getFirst().keyValues())
            .containsEntry("tried", 1)
            .containsEntry("deferred", 1)
            .containsEntry("newHostElsewhere", false);
      }
      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U3, "GRACE_EXPIRED", 0);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U2), anyString(), anyLong());
      verify(lifecycle, never()).changeHost(anyString(), any(), anyString(), anyLong());
    }

    @Test
    @DisplayName("앞쪽 후보가 모두 다른 방 방장이어도 시도 상한과 무관하게 뒤의 다른 후보에게 넘긴다")
    void reachesLaterCandidate() {
      candidates(
          null, false, candidate(U2, 5), candidate(U3, 6), candidate(U4, 7), candidate(U5, 8));
      hostsElsewhere(List.of(U2, U3, U4, U5), Set.of(U2, U3, U4));
      changes(U5, U5, 1);
      completes(0, false);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(lifecycle, times(1))
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
      verify(lifecycle, never()).changeHost(anyString(), any(), anyString(), anyLong());
    }

    @Test
    @DisplayName("보류 해소 대상도 다른 방 방장이면 맨 뒤로 미룬다")
    void defersResolveTarget() {
      candidates(U3, true, candidate(U2, 5));
      hostsElsewhere(List.of(U3, U2), Set.of(U3));
      changes(U2, U2, 1);
      completes(0, false);

      assertThat(delegation().onGraceExpired(new GraceExpiry(R1, U1, 0, U3)))
          .isEqualTo(DelegationOutcome.DELEGATED);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U3), anyString(), anyLong());
      verify(lifecycle, never()).changeHost(eq(R1), eq(U3), anyString(), anyLong());
    }

    @Test
    @DisplayName("접속 후보가 모두 다른 방 방장이면 입장이 가장 이른 사람에게 그대로 넘기고, 기록·위임 완료를 하며 로그에 남긴다")
    void delegatesToHostElsewhereAsLastResort() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      hostsElsewhere(List.of(U2, U3), Set.of(U2, U3));
      changesAnyway(U2);
      completes(0, false);

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

        assertThat(logs.events().getFirst().keyValues())
            .containsEntry("result", "delegated")
            .containsEntry("newHostId", U2)
            .containsEntry("tried", 1)
            .containsEntry("deferred", 2)
            .containsEntry("newHostElsewhere", true);
      }
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
      verify(lifecycle, never()).changeHost(eq(R1), eq(U3), anyString(), anyLong());
      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
      verify(repository).handoverComplete(eq(R1), eq(U1), eq(0L), any());
      assertThat(counter("yris.presence.handover", "result", "delegated")).isEqualTo(1);
    }

    @Test
    @DisplayName("맨 뒤 후보도 참여자가 아니면 그다음 맨 뒤 후보에게 넘긴다")
    void nextHostElsewhereWhenNotMember() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      hostsElsewhere(List.of(U2, U3), Set.of(U2, U3));
      when(lifecycle.changeHost(R1, U2, "GRACE_EXPIRED", 0))
          .thenThrow(new RoomAccessException(RoomErrorCode.NOT_A_MEMBER));
      changesAnyway(U3);
      completes(0, false);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(records).submit(new HandoverRecord(R1, U1, U3, 1, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("접속 후보가 없으면 가리기를 묻지 않고 NO_CANDIDATE다")
    void noCandidateSkipsQuery() {
      candidates(null, false);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.NO_CANDIDATE);
      verify(lifecycle, never()).hostsElsewhere(anyString(), any());
      verifyNoChange();
    }

    @Test
    @DisplayName("가린 뒤 그 사이 다른 방 방장이 돼 HOST_ELSEWHERE면 맨 뒤로 보내고 다음 후보에게 넘긴다")
    void defersWhenBecameHostElsewhere() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenReturn(HostChangeResult.hostElsewhere());
      changes(U3, U3, 1);
      completes(0, false);

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

        assertThat(logs.events().getFirst().keyValues())
            .containsEntry("tried", 2)
            .containsEntry("deferred", 1)
            .containsEntry("newHostElsewhere", false);
      }
      verify(records).submit(new HandoverRecord(R1, U1, U3, 1, "GRACE_EXPIRED", T));
      verify(lifecycle, never()).changeHost(anyString(), any(), anyString(), anyLong());
    }

    @Test
    @DisplayName("그 사이 다른 방 방장이 된 후보밖에 없으면 맨 뒤에서 그대로 넘긴다")
    void delegatesAnywayWhenOnlyCandidateBecameHostElsewhere() {
      candidates(null, false, candidate(U2, 5));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenReturn(HostChangeResult.hostElsewhere());
      changesAnyway(U2);
      completes(0, false);

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

        assertThat(logs.events().getFirst().keyValues())
            .containsEntry("tried", 2)
            .containsEntry("newHostElsewhere", true);
      }
      InOrder order = inOrder(lifecycle);
      order.verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0);
      order.verify(lifecycle).changeHost(R1, U2, "GRACE_EXPIRED", 0);
      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("앞쪽 후보가 그 사이 다른 방 방장이 되면 처음부터 미뤄 둔 후보 뒤에 서고, 다른 후보가 없으면 미뤄 둔 후보가 먼저 받는다")
    void requeuedCandidateGoesAfterDeferredOnes() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      hostsElsewhere(List.of(U2, U3), Set.of(U2));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U3, "GRACE_EXPIRED", 0))
          .thenReturn(HostChangeResult.hostElsewhere());
      changesAnyway(U2);
      completes(0, false);

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

        assertThat(logs.events().getFirst().keyValues())
            .containsEntry("newHostId", U2)
            .containsEntry("tried", 2)
            .containsEntry("deferred", 2)
            .containsEntry("newHostElsewhere", true);
      }
      InOrder order = inOrder(lifecycle);
      order.verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U3, "GRACE_EXPIRED", 0);
      order.verify(lifecycle).changeHost(R1, U2, "GRACE_EXPIRED", 0);
      verify(lifecycle, never()).changeHost(eq(R1), eq(U3), anyString(), anyLong());
      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("시도 상한 안에 맨 뒤 후보까지 닿지 못하면 교체·기록 없이 RETRY다")
    void retriesWhenLimitReachedBeforeLastResort() {
      candidates(
          null, false, candidate(U2, 5), candidate(U3, 6), candidate(U4, 7), candidate(U5, 8));
      hostsElsewhere(List.of(U2, U3, U4, U5), Set.of(U5));
      refuses(U2, RoomErrorCode.NOT_A_MEMBER);
      refuses(U3, RoomErrorCode.NOT_A_MEMBER);
      refuses(U4, RoomErrorCode.NOT_A_MEMBER);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
      verify(lifecycle, never()).changeHost(anyString(), any(), anyString(), anyLong());
      verify(records, never()).submit(any());
    }

    @Test
    @DisplayName(
        "접속 후보가 없어도 RDS가 앞서 있으면(교체가 RDS에만 커밋됨) Redis를 맞추고 그 위임을 기록·완료하며, 맞출 것이 없으면 NO_CANDIDATE다")
    void alignsWithoutCandidate() {
      candidates(null, false);
      when(lifecycle.alignHostIfAhead(R1, 0))
          .thenReturn(Optional.of(new HostChangeResult(HostChangeResult.Outcome.CHANGED, U2, 1)))
          .thenReturn(Optional.empty());
      completes(0, true);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
      verify(repository).handoverComplete(eq(R1), eq(U1), eq(0L), any());
      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.NO_CANDIDATE);
      verifyNoChange();
    }

    @Test
    @DisplayName("정렬 확인이 끝난 방이면 ROOM_ENDED, DB 오류면 RETRY다")
    void alignmentFailures() {
      candidates(null, false);
      when(lifecycle.alignHostIfAhead(R1, 0))
          .thenThrow(new RoomAccessException(RoomErrorCode.ROOM_ENDED))
          .thenThrow(new QueryTimeoutException("db down"));

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.ROOM_ENDED);
      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
    }

    @Test
    @DisplayName("가리기 쿼리가 실패하면 교체하지 않고 RETRY다")
    void retriesWhenQueryFails() {
      candidates(null, false, candidate(U2, 5));
      when(lifecycle.hostsElsewhere(R1, List.of(U2)))
          .thenThrow(new QueryTimeoutException("db down"));

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
      verifyNoChange();
    }
  }

  @Nested
  @DisplayName("교체하지 않는 결과")
  class NoChange {

    @Test
    @DisplayName("후보 읽기 때 부재 방장이 접속해 있으면 교체·기록 없이 HOST_BACK이다")
    void hostBack() {
      when(repository.candidates(R1, U1, null))
          .thenReturn(new CandidateRead(false, 1, false, List.of(candidate(U2, 5))));

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.HOST_BACK);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
      verify(records, never()).submit(any());
    }

    @Test
    @DisplayName("부재 방장 말고 접속자가 없으면 교체 없이 NO_CANDIDATE다")
    void noCandidate() {
      candidates(null, false);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.NO_CANDIDATE);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
    }
  }

  @Nested
  @DisplayName("방장 교체 결과")
  class ChangeOutcomes {

    @Test
    @DisplayName("첫 후보가 참여자가 아니면 같은 기대값으로 다음 후보에게 넘기고, 기록은 부재 방장에서 돌려받은 방장으로 남긴다")
    void movesOnWhenNotMember() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      refuses(U2, RoomErrorCode.NOT_A_MEMBER);
      changes(U3, U3, 1);
      completes(0, false);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0);
      verify(lifecycle).changeHostUnlessHostingElsewhere(R1, U3, "GRACE_EXPIRED", 0);
      verify(records).submit(new HandoverRecord(R1, U1, U3, 1, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("셋 모두 참여자가 아니면 넷째 후보는 부르지 않고 WARN 한 줄과 함께 RETRY이며 기록은 없다")
    void stopsAfterThreeAttempts() {
      candidates(
          null, false, candidate(U2, 5), candidate(U3, 6), candidate(U5, 7), candidate(U4, 8));
      refuses(U2, RoomErrorCode.NOT_A_MEMBER);
      refuses(U3, RoomErrorCode.NOT_A_MEMBER);
      refuses(U5, RoomErrorCode.NOT_A_MEMBER);

      DelegationOutcome outcome;
      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        outcome = delegation().onGraceExpired(expiry());

        assertThat(logs.warnings()).containsExactly("presence.handover");
      }
      assertThat(outcome).isEqualTo(DelegationOutcome.RETRY);
      verify(lifecycle, times(3))
          .changeHostUnlessHostingElsewhere(anyString(), any(), anyString(), anyLong());
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U4), anyString(), anyLong());
      verify(records, never()).submit(any());
      verify(repository, never()).handoverComplete(anyString(), any(), anyLong(), any());
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(
        value = RoomErrorCode.class,
        names = {"ROOM_ENDED", "ROOM_NOT_FOUND"})
    @DisplayName("방이 끝났거나 없으면 다음 후보를 부르지 않고 기록 없이 ROOM_ENDED다")
    void stopsWhenRoomEnded(RoomErrorCode code) {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      refuses(U2, code);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.ROOM_ENDED);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U3), anyString(), anyLong());
      verify(records, never()).submit(any());
    }

    @Test
    @DisplayName("방장 교체 안 Redis 명령이 시간 초과면 다음 후보를 부르지 않고 RETRY다")
    void retriesOnRedisTimeout() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenThrow(new QueryTimeoutException("redis 500ms"));

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U3), anyString(), anyLong());
      verify(records, never()).submit(any());
    }

    @Test
    @DisplayName("Redis 시간 초과로 RETRY였던 처리는 5초 뒤 다시 불리면 같은 후보에게 넘긴다")
    void delegatesOnRetryAfterRedisTimeout() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenThrow(new QueryTimeoutException("redis 500ms"))
          .thenReturn(new HostChangeResult(HostChangeResult.Outcome.CHANGED, U2, 1));
      completes(0, false);
      HostDelegation delegation = delegation();

      assertThat(delegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
      assertThat(delegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);

      verify(lifecycle, times(2)).changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U3), anyString(), anyLong());
      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("순간 장애 목록에 없는 예외도 다음 후보 없이 RETRY다")
    void retriesOnOtherException() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenThrow(new IllegalStateException("unexpected"));

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
      verify(lifecycle, never())
          .changeHostUnlessHostingElsewhere(eq(R1), eq(U3), anyString(), anyLong());
    }
  }

  @Nested
  @DisplayName("기록 조건")
  class RecordCondition {

    @Test
    @DisplayName(
        "첫 처리가 RDS 커밋 뒤 Redis에서 실패해 RETRY였고, 재처리에서 U3을 골라도 돌려받은 (U2, 1)로 기록하며 위임 완료가 새 방장 유예를 건다")
    void recordsReturnedHostAfterPartialFailure() {
      candidates(null, false, candidate(U2, 5), candidate(U3, 10));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenThrow(new RedisSystemException("script failed", new IllegalStateException()));
      HostDelegation delegation = delegation();

      assertThat(delegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
      verify(records, never()).submit(any());

      candidates(null, false, candidate(U3, 10));
      changes(U3, U2, 1);
      completes(0, true);

      assertThat(delegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
      verify(repository).handoverComplete(R1, U1, 0, T);
    }

    @Test
    @DisplayName("강퇴 보정으로 버전이 둘 오른 (U3, 2)가 돌아오면 그 값으로 기록한다")
    void recordsCorrectedVersion() {
      candidates(null, false, candidate(U3, 10));
      changes(U3, U3, 2);
      completes(0, false);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(records).submit(new HandoverRecord(R1, U1, U3, 2, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("보정 뒤 Redis 시간 초과로 RETRY였고, 재처리에서 U4를 골라도 돌려받은 (U3, 2)로 기록한다 — 버전 1 기록은 없다")
    void recordsCorrectedVersionOnRetry() {
      candidates(null, false, candidate(U3, 10));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U3, "GRACE_EXPIRED", 0))
          .thenThrow(new QueryTimeoutException("redis 500ms"));
      HostDelegation delegation = delegation();

      assertThat(delegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);

      candidates(null, false, candidate(U4, 20));
      changes(U4, U3, 2);
      completes(0, true);

      assertThat(delegation.onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(records, times(1)).submit(any());
      verify(records).submit(new HandoverRecord(R1, U1, U3, 2, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("돌려받은 버전이 유예 시작 버전과 같으면(SAME) 기록하지 않지만 위임 완료는 부른다")
    void skipsRecordWhenVersionUnchanged() {
      candidates(null, false, candidate(U2, 5));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenReturn(new HostChangeResult(HostChangeResult.Outcome.SAME, U1, 0));
      completes(0, false);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(records, never()).submit(any());
      verify(repository).handoverComplete(R1, U1, 0, T);
    }

    @Test
    @DisplayName("돌려받은 방장이 부재 방장이면 버전이 올랐어도 기록하지 않는다")
    void skipsRecordWhenAbsentHostReturned() {
      candidates(null, false, candidate(U2, 5));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenReturn(new HostChangeResult(HostChangeResult.Outcome.SAME, U1, 3));
      completes(0, false);

      delegation().onGraceExpired(expiry());

      verify(records, never()).submit(any());
    }

    @Test
    @DisplayName("위임 완료 스크립트가 실패하면 WARN과 함께 RETRY이고 기록은 이미 제출됐다")
    void retriesWhenCompletionFails() {
      candidates(null, false, candidate(U2, 5));
      changes(U2, U2, 1);
      when(repository.handoverComplete(eq(R1), eq(U1), eq(0L), any()))
          .thenThrow(new QueryTimeoutException("redis 500ms"));

      DelegationOutcome outcome;
      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        outcome = delegation().onGraceExpired(expiry());

        assertThat(logs.warnings()).containsExactly("presence.handover");
      }
      assertThat(outcome).isEqualTo(DelegationOutcome.RETRY);
      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
    }
  }

  @Nested
  @DisplayName("방 상태 없음")
  class RoomAbsent {

    private RoomSnapshot room(RoomStatus status) {
      return new RoomSnapshot(
          R1, "방", status, null, null, null, null, 0, 0, null, T, null, null, null, List.of(), null,
          null);
    }

    @Test
    @DisplayName("후보 읽기가 방 상태 없음이면 방 찾기로 되살린 뒤 다시 읽어 위임한다")
    void restoresAndRereads() {
      when(repository.candidates(R1, U1, null))
          .thenReturn(new CandidateRead(true, 0, false, List.of()))
          .thenReturn(new CandidateRead(false, 0, false, List.of(candidate(U2, 5))));
      when(rooms.find(R1)).thenReturn(Optional.of(room(RoomStatus.LIVE)));
      changes(U2, U2, 1);
      completes(0, false);

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.DELEGATED);
      verify(rooms, times(1)).find(R1);
      verify(repository, times(2)).candidates(R1, U1, null);
    }

    @Test
    @DisplayName("되살리려 했는데 방이 없거나 끝났으면 ROOM_ENDED다")
    void endsWhenRoomGone() {
      when(repository.candidates(R1, U1, null))
          .thenReturn(new CandidateRead(true, 0, false, List.of()));
      when(rooms.find(R1)).thenReturn(Optional.of(room(RoomStatus.ENDED)));

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.ROOM_ENDED);
      verify(repository, times(1)).candidates(R1, U1, null);
    }

    @Test
    @DisplayName("다시 읽어도 방 상태가 없으면 RETRY다")
    void retriesWhenStillAbsent() {
      when(repository.candidates(R1, U1, null))
          .thenReturn(new CandidateRead(true, 0, false, List.of()));
      when(rooms.find(R1)).thenReturn(Optional.of(room(RoomStatus.LIVE)));

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
    }

    @Test
    @DisplayName("후보 읽기 자체가 Redis 오류면 예외를 던지지 않고 RETRY다")
    void retriesWhenCandidateReadFails() {
      when(repository.candidates(R1, U1, null)).thenThrow(new QueryTimeoutException("down"));

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(DelegationOutcome.RETRY);
    }
  }

  @Nested
  @DisplayName("관측")
  class Observability {

    @Test
    @DisplayName("위임이 끝나면 결과·시도 수·부재 방장 접속 수를 실은 INFO 한 줄과 결과 지표를 남긴다")
    void logsDelegation() {
      candidates(null, false, candidate(U2, 5));
      changes(U2, U2, 1);
      completes(0, false);

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        delegation().onGraceExpired(expiry());

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("INFO");
                  assertThat(event.message()).isEqualTo("presence.handover");
                  assertThat(event.keyValues())
                      .containsEntry("roomId", R1)
                      .containsEntry("previousHostId", U1)
                      .containsEntry("newHostId", U2)
                      .containsEntry("hostVersion", 1L)
                      .containsEntry("result", "delegated")
                      .containsEntry("tried", 1)
                      .containsEntry("previousHostConnections", 0L);
                });
      }
      assertThat(counter("yris.presence.handover", "result", "delegated")).isEqualTo(1);
      assertThat(counter("yris.presence.handover.previous-host-connected")).isZero();
    }

    @Test
    @DisplayName("위임 완료가 부재 방장 접속 1을 돌려주면 로그 필드가 1이고 별도 카운터가 오른다")
    void countsPreviousHostConnected() {
      candidates(null, false, candidate(U2, 5));
      changes(U2, U2, 1);
      completes(1, false);

      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        delegation().onGraceExpired(expiry());

        assertThat(logs.events().getFirst().keyValues())
            .containsEntry("previousHostConnections", 1L);
      }
      assertThat(counter("yris.presence.handover.previous-host-connected")).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(DelegationOutcome.class)
    @DisplayName("결과마다 지표 태그가 정한 소문자 값이다")
    void tagsEveryOutcome(DelegationOutcome outcome) {
      String expected =
          switch (outcome) {
            case DELEGATED -> "delegated";
            case NO_CANDIDATE -> "no-candidate";
            case HOST_BACK -> "host-back";
            case ROOM_ENDED -> "ended";
            case RETRY -> "retry";
          };
      switch (outcome) {
        case DELEGATED -> {
          candidates(null, false, candidate(U2, 5));
          changes(U2, U2, 1);
          completes(0, false);
        }
        case NO_CANDIDATE -> candidates(null, false);
        case HOST_BACK ->
            when(repository.candidates(R1, U1, null))
                .thenReturn(new CandidateRead(false, 1, false, List.of()));
        case ROOM_ENDED -> {
          candidates(null, false, candidate(U2, 5));
          refuses(U2, RoomErrorCode.ROOM_ENDED);
        }
        case RETRY -> {
          candidates(null, false, candidate(U2, 5));
          when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
              .thenThrow(new QueryTimeoutException("x"));
        }
      }

      assertThat(delegation().onGraceExpired(expiry())).isEqualTo(outcome);
      assertThat(counter("yris.presence.handover", "result", expected)).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("어긋난 유예")
  class StaleGraces {

    private static StaleGrace stale(UUID current, long version, StaleGrace.Mark... marks) {
      return new StaleGrace(R1, current, version, List.of(marks));
    }

    @Test
    @DisplayName("다음 방장을 아는 유예는 부재 방장→다음 방장, 유예 버전 + 1로 기록하고 방장 변경 사건을 지금 방장으로 다시 낸다")
    void recordsAndRepublishesOneStepChange() {
      delegation().onStaleGrace(stale(U2, 1, new StaleGrace.Mark(0, U1, U2)));

      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
      verify(events).publishEvent(new HostChanged(R1, U2, 1, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("유예가 여러 칸 쌓였으면 칸마다 기록하고 방장 변경 사건은 지금 방장으로 한 번만 낸다")
    void recordsEveryKnownStepAndRepublishesOnce() {
      delegation()
          .onStaleGrace(
              stale(U3, 2, new StaleGrace.Mark(0, U1, U2), new StaleGrace.Mark(1, U2, U3)));

      verify(records).submit(new HandoverRecord(R1, U1, U2, 1, "GRACE_EXPIRED", T));
      verify(records).submit(new HandoverRecord(R1, U2, U3, 2, "GRACE_EXPIRED", T));
      verify(records, times(2)).submit(any());
      verify(events).publishEvent(new HostChanged(R1, U3, 2, "GRACE_EXPIRED", T));
      verify(events, times(1)).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("다음 방장을 모르는 유예는 이전 방장을 알 수 없어 기록하지 않고 사건만 다시 낸다")
    void republishesWithoutRecordWhenSuccessorUnknown() {
      delegation().onStaleGrace(stale(U3, 2, new StaleGrace.Mark(0, U1, null)));

      verify(records, never()).submit(any());
      verify(events).publishEvent(new HostChanged(R1, U3, 2, "GRACE_EXPIRED", T));
    }

    @Test
    @DisplayName("다음 방장이 부재 방장 자신이면 기록하지 않는다")
    void skipsRecordWhenSuccessorIsAbsentHost() {
      delegation().onStaleGrace(stale(U1, 1, new StaleGrace.Mark(0, U1, U1)));

      verify(records, never()).submit(any());
    }

    @Test
    @DisplayName("방 상태가 없어 지금 방장을 모르면 아무것도 하지 않는다")
    void ignoresWithoutCurrentHost() {
      delegation().onStaleGrace(stale(null, 0, new StaleGrace.Mark(0, U1, U2)));

      verify(records, never()).submit(any());
      verify(events, never()).publishEvent(any(Object.class));
    }
  }

  @Nested
  @DisplayName("부재 방장 접속 수 로그")
  class PreviousHostConnections {

    private Object loggedConnections() {
      try (CapturedLogs logs = CapturedLogs.of(HostDelegation.class)) {
        delegation().onGraceExpired(expiry());
        return logs.events().getFirst().keyValues().get("previousHostConnections");
      }
    }

    @Test
    @DisplayName("부재 방장이 돌아와 교체하지 않았으면(HOST_BACK) 위임 완료 반환이 없어 null이다")
    void nullForHostBack() {
      when(repository.candidates(R1, U1, null))
          .thenReturn(new CandidateRead(false, 1, false, List.of()));

      assertThat(loggedConnections()).isNull();
    }

    @Test
    @DisplayName("후보가 없으면(NO_CANDIDATE) null이다")
    void nullForNoCandidate() {
      candidates(null, false);

      assertThat(loggedConnections()).isNull();
    }

    @Test
    @DisplayName("방이 끝났으면(ROOM_ENDED) null이다")
    void nullForRoomEnded() {
      candidates(null, false, candidate(U2, 5));
      refuses(U2, RoomErrorCode.ROOM_ENDED);

      assertThat(loggedConnections()).isNull();
    }

    @Test
    @DisplayName("교체가 실패해 다시면(RETRY) null이다")
    void nullForRetry() {
      candidates(null, false, candidate(U2, 5));
      when(lifecycle.changeHostUnlessHostingElsewhere(R1, U2, "GRACE_EXPIRED", 0))
          .thenThrow(new QueryTimeoutException("x"));

      assertThat(loggedConnections()).isNull();
    }

    @Test
    @DisplayName("위임이면(DELEGATED) 위임 완료 스크립트가 돌려준 부재 방장 접속 수다")
    void completionValueForDelegated() {
      candidates(null, false, candidate(U2, 5));
      changes(U2, U2, 1);
      completes(2, false);

      assertThat(loggedConnections()).isEqualTo(2L);
    }
  }
}
