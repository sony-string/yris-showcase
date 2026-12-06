package com.yris.core;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 케이스 20 — Bean Validation이 동작한다.
 *
 * <p>FDH-99의 {@code lang} {@code @Pattern(en|ko)}·FDH-102의 {@code @NotBlank}가 서기 위한 전제다. 이 슬라이스는 검증
 * 엔진의 존재만 확인하고 실제 DTO는 만들지 않는다.
 */
class BeanValidationTest {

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

  private record Probe(@NotBlank String email, @Pattern(regexp = "en|ko") String lang) {}

  @Test
  @DisplayName("제약을 만족하면 위반이 없다")
  void validProbePasses() {
    assertThat(validator.validate(new Probe("a@b.com", "ko"))).isEmpty();
  }

  @Test
  @DisplayName("@NotBlank·@Pattern 위반이 각각 드러난다")
  void violationsAreReported() {
    var violations = validator.validate(new Probe("  ", "jp"));

    assertThat(violations)
        .hasSize(2)
        .extracting(violation -> violation.getPropertyPath().toString())
        .containsExactlyInAnyOrder("email", "lang");
  }
}
