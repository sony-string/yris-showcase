package com.yris.cowatch.common.event;

import java.time.Instant;

/**
 * 방이 끝났다 — 쓰기 포트가 RDS를 끝낸 뒤 Redis 방 키를 지우고 낸다. 같은 방의 사건을 여러 번 받을 수 있으니 받는 쪽은 멱등하게 처리한다.
 *
 * <p>한 방의 사건 가운데 {@code endedNow}가 참인 것은 하나뿐이다 — 어느 호출처(빈 방·회차 완료·로비 대조·대체 구현)가 끝냈든 종료 성공은 그 사건으로 한
 * 번 기록한다.
 *
 * @param roomId 방
 * @param reason RDS의 종료 사유({@code EPISODE_COMPLETED}·{@code EMPTY_TIMEOUT}, 대체 구현 초기화는 {@code
 *     RESET})
 * @param at 발생 시각
 * @param endedNow 이번 호출의 종료 스크립트가 Redis 방 상태를 지웠는지
 * @param createdBySystem 봇이 연 방 — 끝난 방 행의 값. 방장이 바뀌었어도 만든 계정 기준이다
 */
public record RoomEnded(
    String roomId, String reason, Instant at, boolean endedNow, boolean createdBySystem) {

  /**
   * 방 상태를 지웠는지 모르는 발행자용 — 세 필드로 낸 사건은 종료 뒤처리만 하고 종료 성공으로 세지 않는다. 봇이 연 방 값도 모르므로 거짓이다.
   *
   * @param roomId 방
   * @param reason RDS의 종료 사유
   * @param at 발생 시각
   */
  public RoomEnded(String roomId, String reason, Instant at) {
    this(roomId, reason, at, false, false);
  }
}
