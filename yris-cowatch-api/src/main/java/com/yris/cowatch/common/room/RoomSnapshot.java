package com.yris.cowatch.common.room;

import com.yris.cowatch.common.catalog.OttProvider;
import com.yris.cowatch.common.syncstate.SyncState;
import java.time.Instant;
import java.util.List;

/**
 * 방 스냅샷 — REST 입장 응답·단건 조회·{@link RoomAccess#find}와 {@code RoomCreated}가 같은 모양을 쓴다(같이보기 공통 인터페이스
 * 계약의 방 스냅샷 절).
 *
 * <p>없는 값은 생략하지 않고 null로 싣는다 — 스냅샷에서 "아직 없음"과 "모름"을 가르기 위해서다.
 *
 * @param roomId {@code r_} + 32자
 * @param title 방제
 * @param status 방 상태
 * @param visibility 방 종류
 * @param anime 작품
 * @param episodeRange 회차 범위
 * @param host 방장
 * @param hostVersion 방장 버전 — 방장이 바뀔 때마다 1씩 오른다
 * @param viewerCount 응답 시점의 접속자 수. 끝난 방은 0
 * @param me 받는 사람이 참여자면 채운다. 아니면 null
 * @param createdAt 생성 시각
 * @param endedAt 끝난 방만
 * @param closingAt 곧 끝남 — 열린 방이고 확장으로 연결한 회원이 없어 빈 방 마감이 걸려 있으면 그 시각. 아니면 null
 * @param sync 동기화 상태. 아직 없거나 끝난 방이면 null
 * @param subscribe 참여자에게만 — 방·동기화·채팅 목적지
 * @param members 마지막으로 발행한 참여자 목록 — 참여자에게만 싣고 비참여자·끝난 방·보는 사람 없는 조회는 null
 * @param memberVersion 참여자 목록 버전 — {@code members}와 같은 조건으로만 싣는다
 * @param scheduledStartsAt 편성 방이면 지금 이어진 편성의 시작 시각(로비 카드 수준 값). 편성 방이 아니거나, 편성이 다른 방으로 옮겨 갔거나, 끝난
 *     방이면 null
 * @param provider 방 OTT(SPEC-FDH-409-cowatch-api §3.5) — 열린 방은 Redis 방 상태, 끝난 방은 방 행 값.
 *     늘 값이다(null은 {@code NETFLIX}로 둔다 — 칸을 모르는 옛 값)
 */
public record RoomSnapshot(
    String roomId,
    String title,
    RoomStatus status,
    RoomVisibility visibility,
    RoomAnime anime,
    EpisodeRange episodeRange,
    RoomHost host,
    long hostVersion,
    long viewerCount,
    RoomMe me,
    Instant createdAt,
    Instant endedAt,
    Instant closingAt,
    SyncState sync,
    List<String> subscribe,
    List<RoomMember> members,
    Long memberVersion,
    Instant scheduledStartsAt,
    OttProvider provider) {

  public RoomSnapshot {
    if (provider == null) {
      provider = OttProvider.NETFLIX;
    }
  }

  /** OTT 칸을 모르는 옛 값 — {@code NETFLIX}. */
  public RoomSnapshot(
      String roomId,
      String title,
      RoomStatus status,
      RoomVisibility visibility,
      RoomAnime anime,
      EpisodeRange episodeRange,
      RoomHost host,
      long hostVersion,
      long viewerCount,
      RoomMe me,
      Instant createdAt,
      Instant endedAt,
      Instant closingAt,
      SyncState sync,
      List<String> subscribe,
      List<RoomMember> members,
      Long memberVersion,
      Instant scheduledStartsAt) {
    this(
        roomId,
        title,
        status,
        visibility,
        anime,
        episodeRange,
        host,
        hostVersion,
        viewerCount,
        me,
        createdAt,
        endedAt,
        closingAt,
        sync,
        subscribe,
        members,
        memberVersion,
        scheduledStartsAt,
        OttProvider.NETFLIX);
  }

  /** 편성 시작 시각 없이 — 편성 방이 아니거나 끝난 방. OTT 칸을 모르는 옛 값({@code NETFLIX}). */
  public RoomSnapshot(
      String roomId,
      String title,
      RoomStatus status,
      RoomVisibility visibility,
      RoomAnime anime,
      EpisodeRange episodeRange,
      RoomHost host,
      long hostVersion,
      long viewerCount,
      RoomMe me,
      Instant createdAt,
      Instant endedAt,
      Instant closingAt,
      SyncState sync,
      List<String> subscribe,
      List<RoomMember> members,
      Long memberVersion) {
    this(
        roomId,
        title,
        status,
        visibility,
        anime,
        episodeRange,
        host,
        hostVersion,
        viewerCount,
        me,
        createdAt,
        endedAt,
        closingAt,
        sync,
        subscribe,
        members,
        memberVersion,
        null,
        OttProvider.NETFLIX);
  }
}
