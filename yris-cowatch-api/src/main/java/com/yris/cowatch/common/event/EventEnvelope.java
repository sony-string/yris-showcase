package com.yris.cowatch.common.event;

import com.yris.cowatch.common.id.UuidV7;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * 방 이벤트 공통 봉투 — {@code room}·{@code sync} 방송과 개인 큐 알림({@code you-were-kicked}·{@code room.ended})이
 * 같은 껍데기를 쓴다. 채팅 실시간 배열만 봉투가 없다.
 *
 * <p>필드 순서를 바꾸지 않는다 — 서버 간 브리지가 같은 모양을 바이트 그대로 낸다.
 *
 * @param eventId {@code e_} + UUID v7 하이픈 뺀 32자 — 받는 쪽 중복 제거 키
 * @param type 이벤트 이름
 * @param roomId 방
 * @param at 서버 시각(ISO-8601 UTC, 밀리초)
 * @param payload 이벤트 본문 — 없는 값은 null
 */
public record EventEnvelope(String eventId, String type, String roomId, String at, Object payload) {

  /** 새 {@code eventId}와 지금 시각으로 만든다. */
  public static EventEnvelope of(String type, String roomId, Object payload, Clock clock) {
    Instant now = clock.instant();
    return new EventEnvelope(newEventId(now), type, roomId, at(now), payload);
  }

  /**
   * @return {@code e_} + UUID v7 하이픈 뺀 32자
   */
  public static String newEventId(Instant now) {
    return "e_" + UuidV7.next(now).toString().replace("-", "");
  }

  /**
   * @return 밀리초로 자른 ISO-8601 UTC 문자열
   */
  public static String at(Instant instant) {
    return instant.truncatedTo(ChronoUnit.MILLIS).toString();
  }
}
