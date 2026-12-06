package com.yris.cowatch.presence.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;

import com.yris.cowatch.testsupport.CapturedLogs;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그 — 연결 단위 동작(추가·제거·생존 갱신·발행)은 0줄, 유예·빈 방 처리만 방 단위 INFO 한 줄. */
class PresenceLogIntegrationTest extends PresenceIntegrationTestSupport {

  private static final String PRESENCE_LOGGERS = "com.yris.cowatch.presence";

  @BeforeEach
  void quietPublisher() {
    doNothing().when(publisher).request(anyString());
  }

  private static List<CapturedLogs.Event> presenceLines(CapturedLogs logs) {
    return logs.events().stream()
        .filter(event -> event.loggerName().startsWith(PRESENCE_LOGGERS))
        .toList();
  }

  @Test
  @DisplayName("구독·해제·생존 갱신·발행을 각 100번 해도 접속 상태 로거는 한 줄도 남기지 않는다")
  void logsNothingPerConnection() {
    // 비운 뒤 첫 갱신은 재구축(방 단위 한 줄)이라 생존 원소를 먼저 둔다.
    heartbeat.beatOnce();
    awaitRebuild(rebuilder);

    try (CapturedLogs logs = CapturedLogs.root()) {
      for (int i = 0; i < 100; i++) {
        UUID userId = UUID.randomUUID();
        subscribe("c" + i, userId, R1);
        redis.delete(roomKey(R1, "viewer-count-lock"));
        publisher.processDue(R1, "0");
        release("c" + i, userId, R1);
        heartbeat.beatOnce();
      }

      assertThat(events.ofType(ViewerCountPublisher.EVENT_TYPE)).hasSize(100);
      assertThat(presenceLines(logs)).isEmpty();
    }
  }

  @Test
  @DisplayName(
      "유예·빈 방 원소 처리는 방·종류·결과(빈 방 처리기를 부른 원소는 남은 비회원 수까지)만 실은 INFO 한 줄씩이고 사용자·연결 id를 싣지 않는다")
  void logsRoomLevelTimerOutcomes() {
    subscribe("c1", U1, R1);
    subscribe("c2", U2, R1);
    release("c1", U1, R1);
    release("c2", U2, R1);
    clock.setMillis(T + 60_001);

    try (CapturedLogs logs = CapturedLogs.root()) {
      sweeper.sweepOnce();
      sweeper.sweepOnce();

      List<CapturedLogs.Event> lines = presenceLines(logs);
      assertThat(lines)
          .isNotEmpty()
          .allSatisfy(
              line -> {
                assertThat(line.level()).isEqualTo("INFO");
                assertThat(line.message()).isEqualTo("presence.timer");
                if (line.keyValues().containsKey("guestsLeft")) {
                  assertThat(line.keyValues())
                      .containsOnlyKeys("roomId", "type", "result", "guestsLeft")
                      .containsEntry("type", "empty")
                      .containsEntry("guestsLeft", 0L);
                } else {
                  assertThat(line.keyValues()).containsOnlyKeys("roomId", "type", "result");
                }
                assertThat(line.keyValues()).containsEntry("roomId", R1);
                assertThat(line.keyValues().get("type")).isIn("grace", "empty");
              });
      assertThat(lines.toString()).doesNotContain(U1.toString(), U2.toString());
    }
  }
}
