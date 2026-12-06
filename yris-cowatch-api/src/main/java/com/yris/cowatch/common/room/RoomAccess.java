package com.yris.cowatch.common.room;

import java.util.Optional;
import java.util.UUID;

/**
 * 방 접근 권한 — 방 도메인이 내주는 판정의 한 자리다(같이보기 공통 인터페이스 계약의 방 접근 권한 절). 동기화·채팅이 인터셉터와 핸들러에서 부른다.
 *
 * <p>Redis에 없는 방은 RDS로 판정한다 — 열린 방이면 그 자리에서 되살리고, 끝난 방은 종료 후 24시간 동안 끝난 방, 그 뒤와 없는 방은 없는 방이다. 방장은
 * Redis의 지금 방장이 정본이라, 위임 뒤에 처리되는 옛 방장의 요청은 버전 없이도 {@code not-host}로 거절된다.
 */
public interface RoomAccess {

  /**
   * 방 스냅샷 — 받는 사람이 없는 서버 안 조회라 {@code me}·{@code subscribe}는 null이다.
   *
   * @return 끝난 방은 종료 후 24시간까지 {@code status} {@code ENDED}로 돌려준다. 그 뒤와 없는 방은 빈 값
   */
  Optional<RoomSnapshot> find(String roomId);

  /** REST 입장을 통과했고 강퇴되지 않았는지. 끝난 방·없는 방은 false. */
  boolean isMember(String roomId, UUID userId);

  /** 지금 방장인지. 끝난 방·없는 방은 false. */
  boolean isHost(String roomId, UUID userId);

  /**
   * 방장 버전 — 방장이 바뀔 때마다 1씩 오른다. 강퇴는 올리지 않는다.
   *
   * @throws RoomAccessException {@code room-ended} · {@code room-not-found}
   */
  long hostVersion(String roomId);

  /**
   * 참여자가 아니면 거부한다.
   *
   * @throws RoomAccessException {@code room-not-found} · {@code room-ended} · {@code kicked} ·
   *     {@code not-a-member}
   */
  void requireMember(String roomId, UUID userId);

  /**
   * 방장이 아니면 거부한다.
   *
   * @throws RoomAccessException {@code room-not-found} · {@code room-ended} · {@code not-host}
   */
  void requireHost(String roomId, UUID userId);

  /**
   * 방장이 아니거나 기대한 방장 버전이 지금과 다르면 거부한다.
   *
   * @throws RoomAccessException {@code room-not-found} · {@code room-ended} · {@code not-host} ·
   *     {@code host-version-stale}(본문 {@code currentHostVersion})
   */
  void requireHost(String roomId, UUID userId, long expectedHostVersion);
}
