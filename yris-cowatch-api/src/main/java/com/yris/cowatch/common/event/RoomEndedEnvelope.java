package com.yris.cowatch.common.event;

import java.time.Instant;

/**
 * 방 종료 알림 한 건 — 종료를 처리한 서버가 한 번 만들고, 모든 서버가 같은 {@code eventId}로 방 토픽에 방송한다.
 *
 * @param eventId {@code e_} + UUID v7 32자
 * @param roomId 끝난 방
 * @param at 종료 시각
 * @param reason 종료 사유({@code EPISODE_COMPLETED}·{@code EMPTY_TIMEOUT}·대체 구현의 {@code RESET}), 모르면
 *     null
 */
public record RoomEndedEnvelope(String eventId, String roomId, Instant at, String reason) {

  /** 알림 이름. */
  public static final String TYPE = "room.ended";

  /**
   * {@code room.ended} 본문.
   *
   * @param reason 종료 사유, 모르면 null
   */
  public record Payload(String reason) {}

  /**
   * @return 와이어 봉투 — 계약의 {@code room.ended} 모양
   */
  public EventEnvelope toWire() {
    return new EventEnvelope(eventId, TYPE, roomId, EventEnvelope.at(at), new Payload(reason));
  }
}
