package com.yris.cowatch.room.entity;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 방 행·참여 행을 만드는 정적 팩터리. */
class RoomEntityFactoryTest {

  private static final UUID ROOM_UID = UUID.fromString("0192b3c4-5d6e-7f80-9a1b-2c3d4e5f6a7c");
  private static final UUID CREATOR = UUID.fromString("00000000-0000-7000-8000-000000000001");
  private static final Instant NOW = Instant.parse("2026-09-30T00:00:00.123Z");
  private static final Room.RoomSpec SPEC = new Room.RoomSpec("3기 정주행", 17, 4127, 4138, false);

  @Test
  @DisplayName("공개방은 생성자가 방장이고 방장 버전 0·LIVE·공개로 시작하며 비밀번호가 없다")
  void opensPublicRoom() {
    Room room = Room.openPublic(ROOM_UID, SPEC, CREATOR, NOW);

    assertThat(room.getRoomUid()).isEqualTo(ROOM_UID);
    assertThat(room.getTitle()).isEqualTo("3기 정주행");
    assertThat(room.getCowatchTitleId()).isEqualTo(17);
    assertThat(room.getStartCowatchEpisodeId()).isEqualTo(4127);
    assertThat(room.getEndCowatchEpisodeId()).isEqualTo(4138);
    assertThat(room.getVisibility()).isEqualTo(RoomVisibility.PUBLIC);
    assertThat(room.getStatus()).isEqualTo(RoomStatus.LIVE);
    assertThat(room.getCreatedBy()).isEqualTo(CREATOR);
    assertThat(room.getHostUid()).isEqualTo(CREATOR);
    assertThat(room.getHostVersion()).isZero();
    assertThat(room.getJoinCodeHash()).isNull();
    assertThat(room.getCreatedAt()).isEqualTo(NOW);
    assertThat(room.getUpdatedAt()).isEqualTo(NOW);
    assertThat(room.getEndedAt()).isNull();
    assertThat(room.getEndReason()).isNull();
  }

  @Test
  @DisplayName("생성자 참여 행은 방 생성 시각에 입장한 것으로 두고 강퇴 칸은 비운다")
  void createsCreatorParticipation() {
    Room room = Room.openPublic(ROOM_UID, SPEC, CREATOR, NOW);

    RoomParticipation participation = RoomParticipation.creatorOf(room);

    assertThat(participation.getRoomId()).isEqualTo(room.getId());
    assertThat(participation.getUserUid()).isEqualTo(CREATOR);
    assertThat(participation.getJoinedAt()).isEqualTo(NOW);
    assertThat(participation.getKickedAt()).isNull();
    assertThat(participation.getKickedBy()).isNull();
    assertThat(participation.isKicked()).isFalse();
  }
}
