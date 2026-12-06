package com.yris.cowatch.room.entity;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.room.RoomStatus;
import com.yris.cowatch.common.room.RoomVisibility;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * 방 행 — 방이 있는지·끝났는지의 정본이자 Redis에서 빠진 방을 되살리는 원천이다. 지우지 않는다.
 *
 * <p>생성만 엔티티로 쓴다. 종료·방장 교체는 조건부 UPDATE 한 문장이라 엔티티를 거치지 않는다 — 엔티티 저장은 조건을 걸 수 없고, 영속성 문맥의 옛 값을 다시 읽을
 * 수 있다.
 */
@Entity
@Table(name = "room")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Room {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "room_uid", nullable = false, updatable = false)
  private UUID roomUid;

  @Column(nullable = false, length = 50)
  private String title;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private RoomVisibility visibility;

  @Column(name = "cowatch_title_id", nullable = false)
  private long cowatchTitleId;

  @Column(name = "start_cowatch_episode_id", nullable = false)
  private long startCowatchEpisodeId;

  @Column(name = "end_cowatch_episode_id", nullable = false)
  private long endCowatchEpisodeId;

  @Column(name = "join_code_hash")
  private String joinCodeHash;

  @Column(name = "created_by", nullable = false, updatable = false)
  private UUID createdBy;

  /** 봇이 연 방 — 만든 계정이 시스템 계정이면 참. 방장이 바뀌어도 그대로다. */
  @Column(name = "created_by_system", nullable = false, updatable = false)
  private boolean createdBySystem;

  /** 방 OTT(SD-1) — 만든 뒤 바뀌지 않는다. 칸을 모르는 옛 INSERT는 DB 기본값 {@code NETFLIX}다(V28). */
  @Enumerated(EnumType.STRING)
  @Column(nullable = false, updatable = false, length = 16)
  private OttProvider provider;

  @Column(name = "host_uid", nullable = false)
  private UUID hostUid;

  @Column(name = "host_version", nullable = false)
  private long hostVersion;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false)
  private RoomStatus status;

  @Column(name = "end_reason")
  private String endReason;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "ended_at")
  private Instant endedAt;

  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  /**
   * 새 공개방 — 생성자가 방장이고 방장 버전은 0에서 시작한다.
   *
   * <p>{@code roomUid}는 호출자가 발급해 넘긴다. 식별자 자동 생성은 지정한 값을 덮어 고정 ID를 넣을 수 없다.
   *
   * @param roomUid 대외 방 ID(UUID v7)
   * @param spec 방제·작품·회차 범위
   * @param creator 생성자 — 곧 방장
   * @param now 생성 시각
   */
  public static Room openPublic(UUID roomUid, RoomSpec spec, UUID creator, Instant now) {
    Room room = new Room();
    room.roomUid = roomUid;
    room.title = spec.title();
    room.visibility = RoomVisibility.PUBLIC;
    room.cowatchTitleId = spec.cowatchTitleId();
    room.startCowatchEpisodeId = spec.startCowatchEpisodeId();
    room.endCowatchEpisodeId = spec.endCowatchEpisodeId();
    room.createdBy = creator;
    room.createdBySystem = spec.createdBySystem();
    room.provider = spec.provider();
    room.hostUid = creator;
    room.hostVersion = 0;
    room.status = RoomStatus.LIVE;
    room.createdAt = now;
    room.updatedAt = now;
    return room;
  }

  /**
   * 비번방을 연다 — 공개방과 같고 방 종류와 입장 코드 해시만 다르다.
   *
   * @param roomUid 대외 방 ID(UUID v7)
   * @param spec 방제·작품·회차 범위
   * @param creator 생성자 — 곧 방장
   * @param now 생성 시각
   * @param joinCodeHash 입장 코드의 BCrypt 해시
   */
  public static Room openPrivate(
      UUID roomUid, RoomSpec spec, UUID creator, Instant now, String joinCodeHash) {
    Room room = openPublic(roomUid, spec, creator, now);
    room.visibility = RoomVisibility.PRIVATE;
    room.joinCodeHash = joinCodeHash;
    return room;
  }

  /**
   * 방을 만드는 값.
   *
   * @param title 앞뒤 공백을 걷은 방제
   * @param cowatchTitleId 같이보기 작품
   * @param startCowatchEpisodeId 시작 회차
   * @param endCowatchEpisodeId 끝 회차
   * @param createdBySystem 만드는 계정이 시스템 계정인지 — 봇이 연 방
   * @param provider 방 OTT. null이면 {@code NETFLIX}
   */
  public record RoomSpec(
      String title,
      long cowatchTitleId,
      long startCowatchEpisodeId,
      long endCowatchEpisodeId,
      boolean createdBySystem,
      OttProvider provider) {

    public RoomSpec {
      if (provider == null) {
        provider = OttProvider.NETFLIX;
      }
    }

    /** OTT 칸 없이 — {@code NETFLIX} 방. */
    public RoomSpec(
        String title,
        long cowatchTitleId,
        long startCowatchEpisodeId,
        long endCowatchEpisodeId,
        boolean createdBySystem) {
      this(
          title,
          cowatchTitleId,
          startCowatchEpisodeId,
          endCowatchEpisodeId,
          createdBySystem,
          OttProvider.NETFLIX);
    }
  }
}
