package com.yris.core.common.token;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 용도 표지로 가른 키 — 같은 시크릿에서 나와도 서로 겹치지 않는다. */
class SecretKeysTest {

  private static final String SECRET = "refresh-signing-secret-for-unit-test";

  @Test
  @DisplayName("용도 표지를 붙인 키는 표지 없는 키와 다르다")
  void purposeKeyDiffersFromPlainKey() {
    assertThat(SecretKeys.derive(SECRET, "guest-cookie")).isNotEqualTo(SecretKeys.derive(SECRET));
  }

  @Test
  @DisplayName("용도가 다르면 키도 다르고, 같으면 늘 같은 키다")
  void purposeSeparatesKeys() {
    assertThat(SecretKeys.derive(SECRET, "guest-cookie"))
        .isNotEqualTo(SecretKeys.derive(SECRET, "other"))
        .isEqualTo(SecretKeys.derive(SECRET, "guest-cookie"));
  }

  @Test
  @DisplayName("시크릿이 비었으면 용도가 있어도 기동을 멈춘다")
  void rejectsBlankSecretWithPurpose() {
    assertThatThrownBy(() -> SecretKeys.derive(" ", "guest-cookie"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("yris.auth.token");
  }
}
