package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.common.usage.UsageContext;
import com.yris.cowatch.presence.repository.PresenceRedisKeys;
import com.yris.cowatch.presence.repository.TimerKind;
import com.yris.cowatch.room.dto.interdomain.command.CreateRoomCommand;
import com.yris.cowatch.room.service.LobbyReconciler;
import com.yris.cowatch.room.service.RoomCommandService;
import com.yris.cowatch.testsupport.CapturedLogs;
import io.micrometer.core.instrument.Meter;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 대체 구현과 관측 — 고정 방도 운영 규칙으로 끝나고 초기화가 되살리며, 종료 로그·지표에 사용자 식별 값이 없다. */
class RoomCloseStubIntegrationTest extends RoomCloseIntegrationTestSupport {

  private static final Set<String> ROOM_CLOSE_METERS =
      Set.of(
          "yris.presence.room.ended",
          "yris.presence.room-ended.publish.failed",
          "yris.presence.room-ended.purge.failed",
          "yris.presence.reconcile.fixed",
          "yris.presence.episode-completed",
          "yris.presence.room-close.rejected",
          "yris.presence.room-created.timer.failed");

  @Autowired PresenceReconciler reconciler;
  @Autowired LobbyReconciler lobbyReconciler;
  @Autowired RoomCommandService commands;

  @Test
  @DisplayName(
      "대체 프로파일에서 아무도 접속하지 않으면 로비 대조 복구 → 1분 대조가 고정 방에 빈 방 타이머를 걸고 60초 뒤 R1이 EMPTY_TIMEOUT으로 끝나며, 초기화 뒤 R1은 다시 열린다")
  void fixedRoomsFollowEmptyRule() {
    flushRedis();
    redis.opsForZSet().add(PresenceRedisKeys.INSTANCES, registry.instanceId(), T);
    lobbyReconciler.reconcile();
    assertThat(redis.hasKey(PresenceRedisKeys.roomInfo(R1))).isTrue();

    reconciler.reconcileOnce();

    assertThat(timer(TimerKind.EMPTY, R1)).isEqualTo((double) (T + PERIOD));
    assertThat(timer(TimerKind.EMPTY, R2)).isEqualTo((double) (T + PERIOD));
    clock.setMillis(T + PERIOD);
    sweeper.sweepOnce();
    awaitRoomClose();
    assertThat(rdsState(R1)).contains("ENDED/EMPTY_TIMEOUT");
    assertThat(rdsState(R2)).contains("ENDED/EMPTY_TIMEOUT");

    fixtures.reset();

    assertThat(rdsState(R1)).contains("LIVE/null");
    assertThat(roomAccess.find(R1)).isPresent();
  }

  @Test
  @DisplayName("웹에서 만든 방에 60초 넘게 아무도 구독하지 않으면 빈 방으로 끝난다")
  void roomNeverJoinedFromExtensionEnds() {
    String room =
        commands
            .create(
                new CreateRoomCommand(
                    UUID.randomUUID(),
                    "웹 생성",
                    RoomVisibility.PUBLIC,
                    17,
                    4127,
                    4138,
                    null,
                    UsageContext.NONE))
            .roomId();
    clock.setMillis(T + PERIOD + 1);

    sweeper.sweepOnce();
    awaitRoomClose();

    assertThat(rdsState(room)).contains("ENDED/EMPTY_TIMEOUT");
    assertThat(presenceLeftovers(room)).isEmpty();
  }

  @Test
  @DisplayName("종료 경로 전부의 로그는 방 ID만 싣고 사용자 ID를 싣지 않으며, 종료 지표 태그도 정해진 키뿐이다")
  void observabilityCarriesNoUserIds() {
    List<String> users = Stream.of(U1, U2, U3, U4).map(UUID::toString).toList();
    double emptyOk = counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "ok");
    double episodeOk =
        counter("yris.presence.room.ended", "reason", "EPISODE_COMPLETED", "result", "ok");
    double matched = counter("yris.presence.episode-completed", "result", "matched");
    try (CapturedLogs logs = CapturedLogs.root()) {
      subscribe("c2", U2, R1);
      disconnect("c2", U2, R1);
      clock.setMillis(T + PERIOD);
      sweeper.sweepOnce();
      EpisodeRef last = roomAccess.find(R2).orElseThrow().episodeRange().end();
      eventPublisher.publishEvent(new EpisodeCompleted(R2, last, 3, clock.instant()));
      awaitRoomClose();
      reconciler.reconcileOnce();

      List<CapturedLogs.Event> closeEvents =
          logs.events().stream().filter(e -> e.message().startsWith("room.close")).toList();
      assertThat(closeEvents)
          .extracting(CapturedLogs.Event::message)
          .contains("room.close", "room.close.reconcile");
      assertThat(closeEvents)
          .filteredOn(e -> e.message().equals("room.close"))
          .allSatisfy(e -> assertThat(e.keyValues()).containsOnlyKeys("roomId", "reason"));
      assertThat(closeEvents)
          .filteredOn(e -> e.message().equals("room.close.reconcile"))
          .allSatisfy(
              e ->
                  assertThat(e.keyValues())
                      .containsOnlyKeys(
                          "purged",
                          "orphanCleaned",
                          "emptyArmed",
                          "graceArmed",
                          "lobbySynced",
                          "failed",
                          "tookMs"));
      assertThat(closeEvents)
          .allSatisfy(
              e -> {
                String text = e.message() + e.keyValues();
                users.forEach(user -> assertThat(text).doesNotContain(user));
              });
    }
    assertThat(counter("yris.presence.room.ended", "reason", "EMPTY_TIMEOUT", "result", "ok"))
        .isEqualTo(emptyOk + 1);
    assertThat(counter("yris.presence.room.ended", "reason", "EPISODE_COMPLETED", "result", "ok"))
        .isEqualTo(episodeOk + 1);
    assertThat(counter("yris.presence.episode-completed", "result", "matched"))
        .isEqualTo(matched + 1);
    List<Meter> closeMeters =
        meters.getMeters().stream()
            .filter(m -> ROOM_CLOSE_METERS.contains(m.getId().getName()))
            .toList();
    assertThat(closeMeters)
        .allSatisfy(
            m ->
                assertThat(m.getId().getTags())
                    .allSatisfy(
                        tag ->
                            assertThat(tag.getKey())
                                .isIn("reason", "result", "kind", "event", "bot_room")));
  }
}
