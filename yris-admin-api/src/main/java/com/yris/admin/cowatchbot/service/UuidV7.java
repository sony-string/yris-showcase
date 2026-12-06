package com.yris.admin.cowatchbot.service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * UUID v7 발급 — 시스템 계정의 {@code users.uid}(SPEC-FDH-336-admin-be §3.9). core-api 의 규칙을 <strong>글자
 * 그대로</strong> 옮긴 사본이다.
 *
 * <p>원본: {@code yris-core-api/src/main/java/com/yris/core/users/service/UuidV7.java}. 네 상수가 원본과
 * 같은지는 {@code UuidV7Test}가 형제 레포 원문에서 뽑아 대조한다(ARCH-FDH-336 §7). 레이아웃(RFC 9562 §5.7): {@code
 * unix_ts_ms(48) | ver=7(4) | rand_a(12) | var=0b10(2) | rand_b(62)}.
 *
 * <p>빈인 이유: 통합 테스트가 이미 있는 uid 를 내게 갈아 끼워 UNIQUE 경합을 만든다({@code NicknameRules} 선례). 겹침 사전 조회는 두지 않는다
 * — 겹치면 {@code uk_users_uid} 위반이 503 이다.
 */
@Component
public class UuidV7 {

  static final long TIMESTAMP_MASK = 0xFFFF_FFFF_FFFFL;
  static final long VERSION_7 = 0x7000L;
  static final long VARIANT_RFC = 0x8000_0000_0000_0000L;
  static final long VARIANT_MASK = 0x3FFF_FFFF_FFFF_FFFFL;

  private static final SecureRandom RANDOM = new SecureRandom();

  /** 그 시각의 UUID v7 하나. */
  public UUID next(Instant now) {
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
