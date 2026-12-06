package com.yris.cowatch.presence.repository;

/**
 * 서버 색인의 쌍 하나 — 원소 모양은 {@code roomId|connectionId}.
 *
 * @param roomId 방
 * @param connectionId 연결
 */
public record InstancePair(String roomId, String connectionId) {

  static InstancePair parse(String value) {
    int bar = value.indexOf('|');
    return new InstancePair(value.substring(0, bar), value.substring(bar + 1));
  }
}
