package com.yris.cowatch.sync.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.syncstate.EpisodeCompleted;
import com.yris.cowatch.room.service.RoomLifecycle;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 방 도메인 실물과 맞물림(SPEC §4 「A 실물」 #107~#109) — 방 생성 API·방장 교체·종료·회차 완료 종료가 모두 develop의 실제 구현이다. */
class SyncRoomCoreIntegrationTest extends SyncIntegrationTestSupport {

  @Autowired RoomLifecycle lifecycle;

  @Test
  @DisplayName(
      "#107 A 실제 스크립트 — U3 newhost·play 받음 → 교체 뒤 U3 tick 버림, U2 newhost(hv 1) 받음 → 종료 뒤 B 키 0")
  void realRoomScripts() throws Exception {
    String room = createRoom(U3, 17, 4127, 4138);
    assertThat(post("/v1/rooms/" + room + "/join", U2, "{}").statusCode()).isEqualTo(200);
    assertThat(syncKeys(room)).isEqualTo(2);
    Client u3 = connect(U3, room);

    u3.send(room, report("newhost", 1, "PAUSED", 0, 4127));
    u3.send(room, report("play", 2, "PLAYING", 0, 4127));
    awaitUntil(Duration.ofSeconds(5), () -> bus.sync(room).size() == 2);
    assertThat(field(room, "status")).isEqualTo("PLAYING");

    lifecycle.changeHost(room, U2, "GRACE_EXPIRED", 0);
    awaitUntil(Duration.ofSeconds(5), () -> !broadcasts(room, "host-changed").isEmpty());
    Client u2 = connect(U2, room);
    double notHost = counter("yris.sync.rejected", "reason", "not-host");
    u3.send(room, report("tick", 3, "PLAYING", 5_000, 4127));
    awaitUntil(
        Duration.ofSeconds(5), () -> counter("yris.sync.rejected", "reason", "not-host") > notHost);
    u2.send(room, report("newhost", 1, 1, "PLAYING", 6_000, 4127, "81004127"));
    awaitUntil(
        Duration.ofSeconds(5),
        () -> "1".equals(field(room, "reportHostVersion")) && "1".equals(field(room, "reportSeq")));
    assertThat(field(room, "hostReporting")).isEqualTo("1");

    lifecycle.end(room, "RESET");

    awaitUntil(Duration.ofSeconds(5), () -> syncKeys(room) == 0);
  }

  @Test
  @DisplayName(
      "#108 종료 회차 4138 재생 중 U3 tick(1,560,000) → EpisodeCompleted(4138) → 방 도메인이 회차 완료로 방을 끝내고, 종료 사건 처리 뒤 B 키 0")
  void completionClosesRoom() throws Exception {
    String room = createRoom(U3, 17, 4127, 4138);
    onEpisode(room, 4138);
    playing(room, 0, now() - 3_000);
    reportState(room);
    Client u3 = connect(U3, room);

    u3.send(room, report("tick", 11, "PLAYING", 1_560_000, 4138));
    awaitUntil(Duration.ofSeconds(5), () -> !events.events(room).isEmpty());

    assertThat(events.events(room))
        .singleElement()
        .isInstanceOfSatisfying(
            EpisodeCompleted.class,
            c -> assertThat(c.episode()).isEqualTo(new EpisodeRef(4138, 2, 12)));
    awaitUntil(Duration.ofSeconds(10), () -> syncKeys(room) == 0);
    assertThat(rooms.delegate.find(room))
        .get()
        .extracting(r -> r.status())
        .isEqualTo(RoomStatus.ENDED);
  }

  @Test
  @DisplayName("#109 범위 끝 건너뜀 — Rd(A1′) 4137(final 1)에서 완료 보고면 EpisodeCompleted(4138)로 방이 닫힌다")
  void skippedRangeEndCloses() throws Exception {
    catalog.a1Prime = true;
    String rd = createRoom(U3, 17, 4127, 4138);
    onEpisode(rd, 4137);
    hset(rd, "final", "1");
    playing(rd, 0, now() - 3_000);
    reportState(rd);
    Client u3 = connect(U3, rd);

    u3.send(rd, report("pause", 11, "ENDED", 1_500_000, 4137));
    awaitUntil(Duration.ofSeconds(5), () -> events.events(rd).size() >= 2);

    assertThat(events.events(rd))
        .extracting(e -> ((EpisodeCompleted) e).episode().cowatchEpisodeId())
        .containsExactly(4137L, 4138L);
    awaitUntil(Duration.ofSeconds(10), () -> syncKeys(rd) == 0);
    assertThat(rooms.delegate.find(rd))
        .get()
        .extracting(r -> r.status())
        .isEqualTo(RoomStatus.ENDED);
  }
}
