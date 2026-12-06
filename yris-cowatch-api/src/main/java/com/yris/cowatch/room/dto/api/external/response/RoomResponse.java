package com.yris.cowatch.room.dto.api.external.response;

import com.yris.cowatch.common.event.EventEnvelope;
import com.yris.cowatch.common.room.EpisodeRange;
import com.yris.cowatch.common.room.RoomAnime;
import com.yris.cowatch.common.room.RoomHost;
import com.yris.cowatch.common.room.RoomMe;
import com.yris.cowatch.common.room.RoomMember;
import com.yris.cowatch.common.room.RoomSnapshot;
import com.yris.cowatch.common.room.RoomVisibility;
import com.yris.cowatch.common.syncstate.SyncState;
import java.time.Instant;
import java.util.List;

/**
 * 방 스냅샷 응답 — 입장·생성·단건·내 참여가 같은 모양이다. 없는 값은 생략하지 않고 null로 싣는다.
 *
 * <p>서버 안 스냅샷({@link RoomSnapshot})과 칸이 같지만 따로 둔다. 비번방 비참여자에게는 방장 버전까지 가려 내야 하는데, 그 가림은 응답을 조립하는 이
 * 경계에서 한다 — 동기화·채팅이 받는 서버 안 스냅샷은 가리지 않는다. 상태·종류는 enum 대신 문자열로 싣는다.
 *
 * <p>비번방 비참여자(강퇴자 포함)에게는 방 안 정보 — 방장 버전·me·곧 끝남·sync·subscribe·참여자 목록·그 버전 — 를 null로 가리고 로비 카드 수준의
 * 칸만 채운다. 받는 사람이 참여자인지는 스냅샷의 {@code me}로 가른다(참여자에게만 채워진다). 끝난 비번방은 참여 여부와 무관하게 누구에게나 가린다(끝난 방의
 * {@code me}는 늘 null). 참여자 목록도 무엇이 채우든 비참여자에게 새지 않게 명시해서 비운다.
 *
 * @param roomId {@code r_} + 32자
 * @param title 방제
 * @param status 방 상태({@code LIVE}·{@code ENDED})
 * @param visibility 방 종류({@code PUBLIC}·{@code PRIVATE})
 * @param anime 작품
 * @param episodeRange 회차 범위
 * @param host 방장
 * @param hostVersion 방장 버전 — 가린 응답이면 null
 * @param viewerCount 응답 시점의 접속자 수
 * @param me 받는 사람이 참여자면 채운다
 * @param createdAt 생성 시각
 * @param endedAt 끝난 방만
 * @param closingAt 곧 끝남 — 확장으로 연결한 회원이 없어 빈 방 마감이 걸려 있으면 그 시각(방 이벤트 봉투 {@code at}과 같은 형식). 아니면 null
 * @param sync 동기화 상태
 * @param subscribe 참여자에게만
 * @param members 접속 중인 참여자
 * @param memberVersion 참여자 목록 버전
 * @param scheduledStartsAt 편성 방이면 그 편성의 시작 시각, 아니면 null — 로비 카드 수준 값이라 가린 응답에도 싣는다
 * @param provider 방 OTT({@code NETFLIX}·{@code TVING}·{@code COUPANG_PLAY}) — 늘 값. 비번방 참여 창(입장 전)이
 *     OTT 안내를 띄우므로 가린 응답에도 싣는다(SD-4)
 */
public record RoomResponse(
    String roomId,
    String title,
    String status,
    String visibility,
    RoomAnime anime,
    EpisodeRange episodeRange,
    RoomHost host,
    Long hostVersion,
    long viewerCount,
    RoomMe me,
    Instant createdAt,
    Instant endedAt,
    String closingAt,
    SyncState sync,
    List<String> subscribe,
    List<RoomMember> members,
    Long memberVersion,
    Instant scheduledStartsAt,
    String provider) {

  public static RoomResponse of(RoomSnapshot snapshot) {
    boolean masked = snapshot.visibility() == RoomVisibility.PRIVATE && snapshot.me() == null;
    if (masked) {
      return new RoomResponse(
          snapshot.roomId(),
          snapshot.title(),
          snapshot.status().name(),
          snapshot.visibility().name(),
          snapshot.anime(),
          snapshot.episodeRange(),
          snapshot.host(),
          null,
          snapshot.viewerCount(),
          null,
          snapshot.createdAt(),
          snapshot.endedAt(),
          null,
          null,
          null,
          null,
          null,
          snapshot.scheduledStartsAt(),
          snapshot.provider().name());
    }
    return new RoomResponse(
        snapshot.roomId(),
        snapshot.title(),
        snapshot.status().name(),
        snapshot.visibility().name(),
        snapshot.anime(),
        snapshot.episodeRange(),
        snapshot.host(),
        snapshot.hostVersion(),
        snapshot.viewerCount(),
        snapshot.me(),
        snapshot.createdAt(),
        snapshot.endedAt(),
        snapshot.closingAt() == null ? null : EventEnvelope.at(snapshot.closingAt()),
        snapshot.sync(),
        snapshot.subscribe(),
        snapshot.members(),
        snapshot.memberVersion(),
        snapshot.scheduledStartsAt(),
        snapshot.provider().name());
  }
}
