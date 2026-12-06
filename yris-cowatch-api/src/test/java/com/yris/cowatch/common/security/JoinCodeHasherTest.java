package com.yris.cowatch.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 입장 코드 해시 — 코스트 10 BCrypt. */
class JoinCodeHasherTest {

  private final JoinCodeHasher hasher = new JoinCodeHasher();

  @Test
  @DisplayName("해시는 코스트 10 BCrypt 문자열이고 원문과 다르며 매번 소금이 달라진다")
  void hashesWithCostTen() {
    String hash = hasher.hash("Abc123");

    assertThat(hash).startsWith("$2a$10$").isNotEqualTo("Abc123");
    assertThat(hasher.hash("Abc123")).isNotEqualTo(hash);
  }

  @Test
  @DisplayName("같은 코드는 맞다")
  void matchesSameCode() {
    assertThat(hasher.matches("Abc123", hasher.hash("Abc123"))).isTrue();
  }

  @Test
  @DisplayName("대소문자만 달라도 틀리다")
  void rejectsDifferentCase() {
    assertThat(hasher.matches("abc123", hasher.hash("Abc123"))).isFalse();
  }
}
