package com.yris.cowatch.room.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 방·사용자당 한 행 — 참여 기록이자 강퇴 기록이다. 방을 되살릴 때 참여자·강퇴자·입장 순서의 원천이 된다.
 *
 * <p>엔티티로 쓰는 것은 생성자의 참여 행뿐이다. 그 밖의 참여 기록은 {@code (room_id, user_uid)} 기준 upsert 한 문장으로 쓴다 — 같은 기록이
 * 두 번 반영돼도 결과가 같아야 하기 때문이다.
 */
@Entity
@Table(name = "room_participation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RoomParticipation {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "room_id", nullable = false, updatable = false)
  private Long roomId;

  @Column(name = "user_uid", nullable = false, updatable = false)
  private UUID userUid;

  @Column(name = "joined_at", nullable = false)
  private Instant joinedAt;

  @Column(name = "kicked_at")
  private Instant kickedAt;

  @Column(name = "kicked_by")
  private UUID kickedBy;

  /**
   * 생성자의 참여 — 방 행과 한 트랜잭션으로 쓴다. 입장 시각은 생성 시각이다.
   *
   * @param room 방금 저장한 방 행
   */
  public static RoomParticipation creatorOf(Room room) {
    RoomParticipation participation = new RoomParticipation();
    participation.roomId = room.getId();
    participation.userUid = room.getCreatedBy();
    participation.joinedAt = room.getCreatedAt();
    return participation;
  }

  /** 강퇴됐는지. */
  public boolean isKicked() {
    return kickedAt != null;
  }
}
