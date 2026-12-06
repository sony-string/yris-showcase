package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.realtime.LocalTables;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.presence.PresenceProbes.Published;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.service.GuestJoin;
import com.yris.cowatch.room.service.RoomCommandService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 회원 없는 방 종료 — 확장으로 연결한 회원이 0명이면 비회원·채팅 전용 연결이 남아도 60초 뒤 {@code EMPTY_TIMEOUT}으로 끝나고, 그동안 곧 끝남 시각을
 * 스냅샷과 참여자 변화분에 싣는다. 비회원은 방장이 되지 않는다. 위임은 실제 위임 처리기로 돌린다.
 */
class GuestEmptyRoomIntegrationTest extends RoomCloseIntegrationTestSupport {

  /** 비회원 — 입장 순서상 회원 U2·U3보다 먼저 들어온다. */
  private static final UUID GUEST = UUID.fromString("00000000-0000-7000-8000-0000000000a1");

  private static final UsageContext GUEST_USAGE =
      new UsageContext(null, false, "extension", false, true);

  @Autowired HostDelegation hostDelegation;
  @Autowired RoomCommandService commands;

  @BeforeEach
  void guestJoinsFirst() {
    endFixtureR2();
    commands.join(
        R1,
        GUEST,
        null,
        GUEST_USAGE,
        new GuestJoin(
            new com.yris.cowatch.common.profile.DisplayName(GUEST, "졸린고양이", "004213"),
            "203.0.113.7",
            null));
    redis.opsForZSet().add(PresenceRedisKeys.joinOrder(R1), GUEST.toString(), 1);
  }

  private void subscribeGuest(String connectionId) {
    LocalTables.subscribe(registry, connectionId, GUEST, R1, false, GUEST_USAGE);
    presence.onRoomSubscribed(connectionId, GUEST, R1);
  }

  private void subscribeChatOnly(String connectionId, UUID userId) {
    LocalTables.subscribe(registry, connectionId, userId, R1, true, UsageContext.NONE);
    presence.onRoomSubscribed(connectionId, userId, R1);
  }

  /** 다음 위임 한 번을 실제 위임 처리기로 돌린다. */
  private void realDelegation() {
    delegation.next.add(hostDelegation::onGraceExpired);
  }

  private String hostId() {
    return (String) redis.opsForHash().get(PresenceRedisKeys.roomInfo(R1), "hostId");
  }

  private Instant closingAt() {
    return roomQueries.get(R1, U1).closingAt();
  }

  private List<Published> viewerCounts() {
    return events.ofType(ViewerCountPublisher.EVENT_TYPE);
  }

  /** 그 시각에 스윕해 확인 발행을 돌린다 — 시청자 수 잠금은 실제 시간 수명이라 먼저 지운다. */
  private void publishAt(long millis) {
    redis.delete(roomKey(R1, "viewer-count-lock"));
    clock.setMillis(millis);
    sweeper.sweepOnce();
  }

  private String lastClosingAt() {
    List<Published> published = viewerCounts();
    return ((ViewerCountPayload) published.getLast().payload()).closingAt();
  }

  @Test
  @DisplayName("회원 방장이 나가고 비회원만 남으면 비회원은 방장이 되지 않고, 회원이 0명이 된 때부터 60초 뒤 EMPTY_TIMEOUT으로 끝난다")
  void guestsAloneNeverHostAndRoomEnds() {
    subscribe("c1", U1, R1);
    subscribe("c2", U2, R1);
    subscribeGuest("g1");
    disconnect("c1", U1, R1);
    clock.setMillis(T + 30_000);
    disconnect("c2", U2, R1);
    assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + 30_000 + PERIOD));

    clock.setMillis(T + PERIOD);
    realDelegation();
    sweeper.sweepOnce();

    assertThat(delegation.calls).hasSize(1);
    assertThat(hostId()).isEqualTo(U1.toString());
    assertThat(hash(roomKey(R1, "host-grace"))).containsEntry("held", "1");
    verify(lifecycle, never()).end(anyString(), anyString());

    clock.setMillis(T + 30_000 + PERIOD);
    sweeper.sweepOnce();

    verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
    assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
  }

  @Test
  @DisplayName("타이머가 걸린 사이 회원이 확장으로 들어오면 타이머가 풀리고, 방장 유예가 끝날 때 비회원을 건너 그 회원이 방장이 된다")
  void memberArrivalKeepsRoomAndTakesHost() {
    subscribe("c1", U1, R1);
    subscribeGuest("g1");
    disconnect("c1", U1, R1);
    assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + PERIOD));

    clock.setMillis(T + 30_000);
    subscribe("c3", U3, R1);

    assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    clock.setMillis(T + PERIOD);
    realDelegation();
    sweeper.sweepOnce();

    assertThat(hostId()).isEqualTo(U3.toString());
    clock.setMillis(T + 2 * PERIOD);
    sweeper.sweepOnce();
    verify(lifecycle, never()).end(anyString(), anyString());
    assertThat(rdsState(R1)).contains("LIVE/null");
  }

  @Test
  @DisplayName("보류 중이던 방에 회원이 들어오면 다음 스윕에 바로 그 회원이 방장이 되고 방은 이어진다")
  void memberResolvesHeldRoom() {
    subscribe("c1", U1, R1);
    subscribe("c2", U2, R1);
    subscribeGuest("g1");
    disconnect("c1", U1, R1);
    clock.setMillis(T + 30_000);
    disconnect("c2", U2, R1);
    clock.setMillis(T + PERIOD);
    realDelegation();
    sweeper.sweepOnce();
    assertThat(hash(roomKey(R1, "host-grace"))).containsEntry("held", "1");

    clock.setMillis(T + PERIOD + 5_000);
    subscribe("c3", U3, R1);
    realDelegation();
    sweeper.sweepOnce();

    assertThat(hostId()).isEqualTo(U3.toString());
    assertThat(timer(TimerKind.EMPTY, R1)).isNull();
    clock.setMillis(T + 30_000 + 2 * PERIOD);
    sweeper.sweepOnce();
    verify(lifecycle, never()).end(anyString(), anyString());
  }

  @Test
  @DisplayName("곧 끝남은 회원이 0명인 동안 스냅샷과 참여자 변화분에 실리고, 회원이 들어와 풀리면 둘 다에서 사라진다")
  void closingAtFollowsTimer() {
    subscribe("c1", U1, R1);
    subscribeGuest("g1");
    publishAt(T + 1_000);
    assertThat(closingAt()).isNull();
    assertThat(lastClosingAt()).isNull();

    disconnect("c1", U1, R1);
    // 앞 발행이 2초 뒤 확인 발행을 걸어 두어 그 뒤에 돈다.
    publishAt(T + 3_000);

    Instant closing = Instant.ofEpochMilli(T + 1_000 + PERIOD);
    assertThat(closingAt()).isEqualTo(closing);
    assertThat(lastClosingAt()).isEqualTo(EventEnvelope.at(closing));

    clock.setMillis(T + 10_000);
    subscribe("c2", U2, R1);
    publishAt(T + 11_000);

    assertThat(closingAt()).isNull();
    assertThat(lastClosingAt()).isNull();
  }

  @Test
  @DisplayName("웹 채팅 전용 연결의 회원만 남아도 회원 확장 연결이 0명이라 60초 뒤 EMPTY_TIMEOUT으로 끝난다")
  void chatOnlyMembersDoNotKeepRoom() {
    subscribe("c1", U1, R1);
    subscribeChatOnly("w2", U2);
    disconnect("c1", U1, R1);

    clock.setMillis(T + PERIOD);
    sweeper.sweepOnce();

    verify(lifecycle, times(1)).end(R1, "EMPTY_TIMEOUT");
    assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
  }
}
