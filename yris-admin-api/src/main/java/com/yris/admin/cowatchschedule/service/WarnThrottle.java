package com.yris.admin.cowatchschedule.service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * 같은 경고를 창 하나에 한 번만 — 편성 실행이 5초마다 돌아, 감독이 내려가 있거나 빈 계정이 없는 동안 같은 WARN 이 5초마다 쌓이지 않게 한다. 막힌 줄은 부르는
 * 쪽이 DEBUG 로 낮춘다.
 *
 * <p>편성 실행 한 스레드만 부른다(예약 작업은 겹쳐 돌지 않는다). 창이 지난 키는 부를 때마다 지워 쌓이지 않는다.
 */
final class WarnThrottle {

  private final Duration window;
  private final Map<String, Instant> lastWarned = new HashMap<>();

  WarnThrottle(Duration window) {
    this.window = window;
  }

  /** 이 키로 지금 WARN 을 남겨도 되나 — 창 안에 이미 남겼으면 false. true 면 지금을 적는다. */
  boolean allow(String key, Instant now) {
    lastWarned.values().removeIf(at -> !at.plus(window).isAfter(now));
    if (lastWarned.containsKey(key)) {
      return false;
    }
    lastWarned.put(key, now);
    return true;
  }
}
