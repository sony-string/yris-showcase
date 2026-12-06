package com.yris.core.users.service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/**
 * UUID v7 발급 — 대외 노출 사용자 식별자 {@code users.uid} (§6 D-10).
 *
 * <p><b>직접 조립하는 이유</b>: JDK의 {@link UUID#randomUUID()}는 v4(순수 무작위)라 시간 정렬성이 없고, JDK 25에도 v7 생성 API가
 * 없다. v7은 상위 48비트가 epoch ms라 <b>생성 순서대로 정렬</b>되어 인덱스 지역성이 유지된다 — v4를 기각한 이유가 그것이다(§6 D-10).
 *
 * <p>레이아웃(RFC 9562 §5.7): {@code unix_ts_ms(48) | ver=7(4) | rand_a(12) | var=0b10(2) |
 * rand_b(62)}.
 */
final class UuidV7 {

  private static final SecureRandom RANDOM = new SecureRandom();

  private static final long TIMESTAMP_MASK = 0xFFFF_FFFF_FFFFL;
  private static final long VERSION_7 = 0x7000L;
  private static final long VARIANT_RFC = 0x8000_0000_0000_0000L;
  private static final long VARIANT_MASK = 0x3FFF_FFFF_FFFF_FFFFL;

  private UuidV7() {}

  static UUID next(Instant now) {
    byte[] random = new byte[10];
    RANDOM.nextBytes(random);

    long high = (now.toEpochMilli() & TIMESTAMP_MASK) << 16;
    high |= VERSION_7;
    high |= ((random[0] & 0x0FL) << 8) | (random[1] & 0xFFL);

    long low = 0;
    for (int index = 2; index < random.length; index++) {
      low = (low << 8) | (random[index] & 0xFFL);
    }
    low = (low & VARIANT_MASK) | VARIANT_RFC;

    return new UUID(high, low);
  }
}
