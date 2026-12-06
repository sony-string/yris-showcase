package com.yris.cowatch.common.id;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;

/**
 * UUID v7 발급 — 대외 방 ID({@code room.room_uid})와 실시간 봉투의 {@code eventId}. core의 사용자 식별자 발급과 같은 방식이다.
 *
 * <p><b>직접 조립하는 이유</b>: JDK의 {@link UUID#randomUUID()}는 v4(순수 무작위)라 시간 정렬성이 없고, JDK 25에도 v7 생성 API가
 * 없다. v7은 상위 48비트가 epoch ms라 <b>생성 순서대로 정렬</b>되어 인덱스 지역성이 유지되고, 추측할 수 없어 방 주소가 새지 않는다.
 *
 * <p>레이아웃(RFC 9562의 UUIDv7): {@code unix_ts_ms(48) | ver=7(4) | rand_a(12) | var=0b10(2) |
 * rand_b(62)}.
 */
public final class UuidV7 {

  private static final SecureRandom RANDOM = new SecureRandom();

  private static final long TIMESTAMP_MASK = 0xFFFF_FFFF_FFFFL;
  private static final long VERSION_7 = 0x7000L;
  private static final long VARIANT_RFC = 0x8000_0000_0000_0000L;
  private static final long VARIANT_MASK = 0x3FFF_FFFF_FFFF_FFFFL;

  private UuidV7() {}

  public static UUID next(Instant now) {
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
