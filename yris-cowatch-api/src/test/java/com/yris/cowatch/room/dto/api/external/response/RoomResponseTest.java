package com.yris.cowatch.room.dto.api.external.response;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.catalog.AnimeTitle;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.EpisodeRef;
import com.yris.cowatch.common.room.OttRef;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomMe;
import com.yris.cowatch.common.room.RoomMember;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.syncstate.SyncState;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 응답 조립의 비번방 가림 — 참여자 목록까지 채워진 스냅샷을 넣어 비워지는지 본다. */
class RoomResponseTest {

  private static final UUID HOST = UUID.fromString("00000000-0000-7000-8000-000000000002");
  private static final Instant CREATED = Instant.parse("2026-09-30T00:00:00Z");
  private static final Instant CLOSING = Instant.parse("2026-09-30T00:01:00.120Z");

  private static RoomSnapshot snapshot(RoomVisibility visibility, RoomStatus status, RoomMe me) {
    return new RoomSnapshot(
        "r_00000000000070008000000000000102",
        "예시 작품 비번방",
        status,
        visibility,
        new RoomAnime(23, null, new AnimeTitle("예시 작품", null), null, null),
        new EpisodeRange(new EpisodeRef(2301, 1, 1), new EpisodeRef(2303, 1, 3)),
        new RoomHost(HOST, "영표", "000002"),
        3,
        2,
        me,
        CREATED,
        status == RoomStatus.ENDED ? CREATED.plusSeconds(60) : null,
        status == RoomStatus.LIVE ? CLOSING : null,
        new SyncState(
            new EpisodeRef(2302, 1, 2),
            true,
            1_000,
            CREATED,
            4,
            new OttRef("NETFLIX", "v", "u", "OK")),
        me == null ? null : List.of("/topic/rooms/r/room"),
        List.of(new RoomMember(HOST, "영표", "000002", true)),
        7L);
  }

  @Test
  @DisplayName("비번방 비참여자에게는 방장 버전·me·곧 끝남·sync·subscribe·참여자 목록·그 버전을 비우고 나머지는 채운다")
  void masksPrivateRoomForOutsider() {
    RoomResponse response =
        RoomResponse.of(snapshot(RoomVisibility.PRIVATE, RoomStatus.LIVE, null));

    assertThat(response.hostVersion()).isNull();
    assertThat(response.me()).isNull();
    assertThat(response.closingAt()).isNull();
    assertThat(response.sync()).isNull();
    assertThat(response.subscribe()).isNull();
    assertThat(response.members()).isNull();
    assertThat(response.memberVersion()).isNull();
    assertThat(response.title()).isEqualTo("예시 작품 비번방");
    assertThat(response.anime()).isNotNull();
    assertThat(response.episodeRange()).isNotNull();
    assertThat(response.host().userId()).isEqualTo(HOST);
    assertThat(response.viewerCount()).isEqualTo(2);
    assertThat(response.createdAt()).isEqualTo(CREATED);
  }

  @Test
  @DisplayName("비번방 참여자에게는 전체를 싣는다")
  void keepsPrivateRoomForMember() {
    RoomResponse response =
        RoomResponse.of(snapshot(RoomVisibility.PRIVATE, RoomStatus.LIVE, new RoomMe(HOST, true)));

    assertThat(response.hostVersion()).isEqualTo(3);
    assertThat(response.sync()).isNotNull();
    assertThat(response.members()).hasSize(1);
    assertThat(response.memberVersion()).isEqualTo(7);
    assertThat(response.closingAt()).isEqualTo("2026-09-30T00:01:00.120Z");
  }

  @Test
  @DisplayName("끝난 비번방도 가리고 종료 상태·시각은 싣는다")
  void masksEndedPrivateRoom() {
    RoomResponse response =
        RoomResponse.of(snapshot(RoomVisibility.PRIVATE, RoomStatus.ENDED, null));

    assertThat(response.status()).isEqualTo("ENDED");
    assertThat(response.endedAt()).isNotNull();
    assertThat(response.hostVersion()).isNull();
    assertThat(response.members()).isNull();
  }

  @Test
  @DisplayName("공개방 비참여자에게는 가리지 않는다")
  void keepsPublicRoomForOutsider() {
    RoomResponse response = RoomResponse.of(snapshot(RoomVisibility.PUBLIC, RoomStatus.LIVE, null));

    assertThat(response.hostVersion()).isEqualTo(3);
    assertThat(response.sync()).isNotNull();
    assertThat(response.members()).hasSize(1);
  }
}
