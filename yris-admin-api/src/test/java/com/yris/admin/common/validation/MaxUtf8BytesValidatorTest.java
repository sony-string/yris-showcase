package com.yris.admin.common.validation;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** 바이트 상한이 문자 수가 아니라 인코딩 길이를 센다. */
class MaxUtf8BytesValidatorTest {

  private static ValidatorFactory factory;
  private static Validator validator;

  @BeforeAll
  static void setUp() {
    factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  @AfterAll
  static void tearDown() {
    factory.close();
  }

  private record Probe(@MaxUtf8Bytes(72) String value) {}

  @Nested
  @DisplayName("경계")
  class Boundary {

    @Test
    @DisplayName("정확히 72바이트는 통과한다")
    void acceptsExactLimit() {
      String value = "a".repeat(72);

      assertThat(value.getBytes(StandardCharsets.UTF_8)).hasSize(72);
      assertThat(validator.validate(new Probe(value))).isEmpty();
    }

    @Test
    @DisplayName("73바이트는 거부한다")
    void rejectsOneByteOver() {
      assertThat(validator.validate(new Probe("a".repeat(73)))).hasSize(1);
    }
  }

  @Nested
  @DisplayName("문자 수가 아니라 바이트 수")
  class ByteLength {

    @Test
    @DisplayName("한글 25자는 75바이트라 거부한다 — 문자 수로 세면 통과해 버린다")
    void rejectsKoreanBeyondByteLimit() {
      String value = "가".repeat(25);

      assertThat(value).hasSize(25);
      assertThat(value.getBytes(StandardCharsets.UTF_8)).hasSize(75);
      assertThat(validator.validate(new Probe(value))).hasSize(1);
    }

    @Test
    @DisplayName("한글 24자는 72바이트라 통과한다")
    void acceptsKoreanAtByteLimit() {
      String value = "가".repeat(24);

      assertThat(value.getBytes(StandardCharsets.UTF_8)).hasSize(72);
      assertThat(validator.validate(new Probe(value))).isEmpty();
    }
  }

  @Test
  @DisplayName("null은 이 제약의 관심 밖이다 — 필수 여부는 다른 제약이 말한다")
  void ignoresNull() {
    assertThat(validator.validate(new Probe(null))).isEmpty();
  }
}
