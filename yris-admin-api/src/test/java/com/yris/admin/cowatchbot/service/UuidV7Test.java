package com.yris.admin.cowatchbot.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.SiblingRepos;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * UUID v7 사본(SPEC-FDH-336-admin-be §3.9 · ARCH-FDH-336 §7) — 성질 테스트와 core 원문 대조.
 *
 * <p>규칙이 core·admin 두 곳에 있다. 원본이 바뀌면 대조 테스트가 먼저 빨개진다. 형제 레포가 없으면 건너뛰지 않고 스키마 적재와 같은 문구로 실패한다
 * ({@code NicknameRulesTest} 선례).
 */
class UuidV7Test {

  private static final String CORE_UUID_V7 =
      "yris-core-api/src/main/java/com/yris/core/users/service/UuidV7.java";

  private final UuidV7 uuidV7 = new UuidV7();

  @Test
  @DisplayName(
      "케이스 18 — 1,000회: version 7 · variant 2 · 상위 48비트 = t epoch ms · 같은 ms 값이 모두 다름 · t+1ms 는 1 큼")
  void properties() {
    Instant t = Instant.parse("2026-10-24T01:10:00.123456789Z");
    Set<UUID> seen = new HashSet<>();
    for (int i = 0; i < 1_000; i++) {
      UUID uuid = uuidV7.next(t);
      assertThat(uuid.version()).isEqualTo(7);
      assertThat(uuid.variant()).isEqualTo(2);
      assertThat(uuid.getMostSignificantBits() >>> 16).isEqualTo(t.toEpochMilli());
      seen.add(uuid);
    }
    assertThat(seen).hasSize(1_000);

    UUID later = uuidV7.next(t.plusMillis(1));
    assertThat(later.getMostSignificantBits() >>> 16).isEqualTo(t.toEpochMilli() + 1);
  }

  @Test
  @DisplayName(
      "케이스 19 — core UuidV7 원문의 TIMESTAMP_MASK·VERSION_7·VARIANT_RFC·VARIANT_MASK 리터럴이 사본 상수와 같다")
  void constantsMatchCoreSource() throws IOException {
    String source = Files.readString(SiblingRepos.file(CORE_UUID_V7), StandardCharsets.UTF_8);

    assertThat(longLiteral(source, "TIMESTAMP_MASK")).isEqualTo(UuidV7.TIMESTAMP_MASK);
    assertThat(longLiteral(source, "VERSION_7")).isEqualTo(UuidV7.VERSION_7);
    assertThat(longLiteral(source, "VARIANT_RFC")).isEqualTo(UuidV7.VARIANT_RFC);
    assertThat(longLiteral(source, "VARIANT_MASK")).isEqualTo(UuidV7.VARIANT_MASK);
  }

  /** {@code static final long NAME = <리터럴>;}의 값 — 16진·10진, 밑줄·{@code L} 접미 허용. */
  static long longLiteral(String source, String name) {
    Matcher matcher =
        Pattern.compile(
                "static\\s+final\\s+long\\s+" + name + "\\s*=\\s*([0-9A-Fa-fxX_]+)[lL]?\\s*;")
            .matcher(source);
    assertThat(matcher.find()).as("원문에서 %s 를 찾지 못했다 — 원본 구조가 바뀌었다", name).isTrue();
    String literal = matcher.group(1).replace("_", "");
    if (literal.startsWith("0x") || literal.startsWith("0X")) {
      return Long.parseUnsignedLong(literal.substring(2), 16);
    }
    return Long.parseLong(literal);
  }
}
