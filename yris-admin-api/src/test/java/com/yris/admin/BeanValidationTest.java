package com.yris.admin;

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
 * Bean Validation이 동작한다.
 *
 * <p>어드민 첫 엔드포인트(로그인 — FDH-133)의 {@code @NotBlank} 입력 검증이 서기 위한 전제다. 이 셋업은 검증 엔진의 존재만 확인하고 실제 DTO는
 * 만들지 않는다.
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
