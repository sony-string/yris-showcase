package com.yris.cowatch.room.service;

import static com.yris.cowatch.room.service.RoomFixtures.GUEST;
import static com.yris.cowatch.room.service.RoomFixtures.HOST;
import static com.yris.cowatch.room.service.RoomFixtures.OTHER;
import static com.yris.cowatch.room.service.RoomFixtures.ROOM;
import static com.yris.cowatch.room.service.RoomFixtures.endedRow;
import static com.yris.cowatch.room.service.RoomFixtures.openState;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yris.cowatch.common.event.MemberKicked;
import com.yris.cowatch.common.event.SessionControl;
import com.yris.cowatch.common.room.RoomAccessException;
import com.yris.cowatch.common.room.RoomErrorCode;
import com.yris.cowatch.room.repository.KickOutcome;
import com.yris.cowatch.room.repository.RoomRedisRepository;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.QueryTimeoutException;

/**
 * 강퇴의 판정 분기 — 검사 순서, 사건·회수 순서, 결과마다 남기는 로그·지표. 스크립트 자체는 저장소 테스트가 본다.
 */
class KickServiceTest {

  private static final Instant NOW = Instant.parse("2026-09-30T01:00:00.123456Z");

  private final RoomRedisRepository redis = mock(RoomRedisRepository.class);
  private final RoomLookup lookup = mock(RoomLookup.class);
  private final SessionControl sessions = mock(SessionControl.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private final KickService service =
      new KickService(redis, lookup, sessions, events, meters, Clock.fixed(NOW, ZoneOffset.UTC));

  private double kicks(String result) {
    var counter = meters.find("yris.room.kick").tag("result", result).counter();
    return counter == null ? 0 : counter.count();
  }

  @Nested
  @DisplayName("스크립트 전 판정")
  class BeforeScript {

    @Test
    @DisplayName("형식이 틀린 방 ID는 Redis 없이 room-not-found이고 not_found로 남긴다")
    void rejectsMalformedId() {
      assertRejected(() -> service.kick("abc", HOST, GUEST), RoomErrorCode.ROOM_NOT_FOUND);

      verifyNoInteractions(redis, lookup, sessions, events);
      assertThat(kicks("not_found")).isEqualTo(1);
    }

    @Test
    @DisplayName("대상이 요청자 자신이면 Redis를 읽지 않고 cannot-kick-self이고 self로 남긴다")
    void rejectsSelfWithoutRedis() {
      assertRejected(() -> service.kick(ROOM, GUEST, GUEST), RoomErrorCode.CANNOT_KICK_SELF);

      verifyNoInteractions(redis, lookup, sessions, events);
      assertThat(kicks("self")).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("스크립트 판정")
  class Script {

    @Test
    @DisplayName("강퇴하면 스크립트 → 사건(대상·실행자·ms로 자른 시각) → 회수 순서이고, 사건·회수 전에 kicked 한 줄을 남긴다")
    void kicksInOrder() {
      when(redis.kick(ROOM, HOST, GUEST)).thenReturn(KickOutcome.KICKED);

      try (CapturedLogs logs = CapturedLogs.of(KickService.class)) {
        service.kick(ROOM, HOST, GUEST);

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("INFO");
                  assertThat(event.message()).isEqualTo("room.kick");
                  assertThat(event.keyValues())
                      .isEqualTo(
                          Map.of(
                              "roomId",
                              ROOM,
                              "userId",
                              HOST,
                              "targetId",
                              GUEST,
                              "result",
                              "kicked"));
                });
      }
      InOrder order = inOrder(redis, events, sessions);
      order.verify(redis).kick(ROOM, HOST, GUEST);
      order
          .verify(events)
          .publishEvent(
              new MemberKicked(ROOM, GUEST, HOST, Instant.parse("2026-09-30T01:00:00.123Z")));
      order.verify(sessions).revoke(ROOM, GUEST);
      assertThat(kicks("kicked")).isEqualTo(1);
    }

    @Test
    @DisplayName("이미 강퇴된 대상은 사건 없이 회수만 다시 부른다")
    void revokesAgainWhenAlreadyKicked() {
      when(redis.kick(ROOM, HOST, GUEST)).thenReturn(KickOutcome.ALREADY_KICKED);

      service.kick(ROOM, HOST, GUEST);

      verify(sessions).revoke(ROOM, GUEST);
      verifyNoInteractions(events);
      assertThat(kicks("already_kicked")).isEqualTo(1);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
      "NOT_HOST, NOT_HOST, not_host",
      "NOT_MEMBER, NOT_A_MEMBER, not_member",
      "SELF, CANNOT_KICK_SELF, self"
    })
    @DisplayName("스크립트의 거절 결과는 그 오류이고 사건·회수 없이 결과를 한 번 남긴다 — 비방장·참여자 아닌 대상·방장 지정")
    void rejectsByScriptOutcome(KickOutcome outcome, RoomErrorCode expected, String result) {
      when(redis.kick(ROOM, OTHER, GUEST)).thenReturn(outcome);

      assertRejected(() -> service.kick(ROOM, OTHER, GUEST), expected);

      verifyNoInteractions(sessions, events);
      assertThat(kicks(result)).isEqualTo(1);
    }
  }

  @Nested
  @DisplayName("Redis에 없는 방")
  class Missing {

    @Test
    @DisplayName("방 찾기가 비면 room-not-found이고 not_found를 한 번 남긴다")
    void notFoundWhenLookupEmpty() {
      when(redis.kick(ROOM, HOST, GUEST)).thenReturn(KickOutcome.MISSING);
      when(lookup.find(ROOM, "kick")).thenReturn(Optional.empty());

      assertRejected(() -> service.kick(ROOM, HOST, GUEST), RoomErrorCode.ROOM_NOT_FOUND);

      assertThat(kicks("not_found")).isEqualTo(1);
      verifyNoInteractions(sessions, events);
    }

    @Test
    @DisplayName("방 찾기가 끝난 방이면 room-ended이고 ended를 한 번 남긴다")
    void endedWhenLookupEnded() {
      when(redis.kick(ROOM, HOST, GUEST)).thenReturn(KickOutcome.MISSING);
      when(lookup.find(ROOM, "kick"))
          .thenReturn(Optional.of(new RoomView.Ended(endedRow("EMPTY_TIMEOUT"))));

      assertRejected(() -> service.kick(ROOM, HOST, GUEST), RoomErrorCode.ROOM_ENDED);

      assertThat(kicks("ended")).isEqualTo(1);
      verifyNoInteractions(sessions, events);
    }

    @Test
    @DisplayName("열린 방이면 되살린 뒤 스크립트를 한 번 더 돌리고, 결과 한 줄만 남긴다")
    void runsAgainAfterRestore() {
      when(redis.kick(ROOM, HOST, GUEST)).thenReturn(KickOutcome.MISSING, KickOutcome.KICKED);
      when(lookup.find(ROOM, "kick"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));

      service.kick(ROOM, HOST, GUEST);

      verify(redis, times(2)).kick(ROOM, HOST, GUEST);
      verify(sessions).revoke(ROOM, GUEST);
      assertThat(meters.find("yris.room.kick").counters())
          .singleElement()
          .satisfies(counter -> assertThat(counter.count()).isEqualTo(1));
    }

    @Test
    @DisplayName("되살린 직후 다시 없으면 room-ended다")
    void endedRightAfterRestore() {
      when(redis.kick(ROOM, HOST, GUEST)).thenReturn(KickOutcome.MISSING, KickOutcome.MISSING);
      when(lookup.find(ROOM, "kick"))
          .thenReturn(Optional.of(new RoomView.Open(openState(HOST, 0))));

      assertRejected(() -> service.kick(ROOM, HOST, GUEST), RoomErrorCode.ROOM_ENDED);
    }
  }

  @Nested
  @DisplayName("장애")
  class Failures {

    @Test
    @DisplayName("스크립트가 예외로 끝나면 사건·회수 없이 그대로 던지고 WARN unknown을 남긴다")
    void reportsUnknownOutcome() {
      when(redis.kick(ROOM, HOST, GUEST)).thenThrow(new QueryTimeoutException("redis slow"));

      try (CapturedLogs logs = CapturedLogs.of(KickService.class)) {
        assertThatThrownBy(() -> service.kick(ROOM, HOST, GUEST))
            .isInstanceOf(QueryTimeoutException.class);

        assertThat(logs.events())
            .singleElement()
            .satisfies(
                event -> {
                  assertThat(event.level()).isEqualTo("WARN");
                  assertThat(event.keyValues()).containsEntry("result", "unknown");
                });
      }
      verifyNoInteractions(sessions, events);
      assertThat(kicks("unknown")).isEqualTo(1);
    }

    @Test
    @DisplayName("회수가 실패하면 사건은 낸 채로 다시 던지고 ERROR room.kick.revoke-failed와 실패 지표를 남긴다")
    void rethrowsRevokeFailure() {
      when(redis.kick(ROOM, HOST, GUEST)).thenReturn(KickOutcome.KICKED);
      doThrow(new IllegalStateException("broker down")).when(sessions).revoke(ROOM, GUEST);

      try (CapturedLogs logs = CapturedLogs.of(KickService.class)) {
        assertThatThrownBy(() -> service.kick(ROOM, HOST, GUEST))
            .isInstanceOf(IllegalStateException.class);

        assertThat(logs.events())
            .extracting(CapturedLogs.Event::level, CapturedLogs.Event::message)
            .containsExactly(tuple("INFO", "room.kick"), tuple("ERROR", "room.kick.revoke-failed"));
        assertThat(logs.events().get(1).keyValues())
            .containsEntry("roomId", ROOM)
            .containsEntry("userId", HOST)
            .containsEntry("targetId", GUEST)
            .containsEntry("exception", IllegalStateException.class.getName());
      }
      verify(events).publishEvent(any(MemberKicked.class));
      assertThat(meters.counter("yris.room.kick.revoke.failed").count()).isEqualTo(1);
    }
  }

  private static void assertRejected(ThrowingCallable call, RoomErrorCode expected) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            RoomAccessException.class, e -> assertThat(e.errorCode()).isEqualTo(expected));
  }
}
