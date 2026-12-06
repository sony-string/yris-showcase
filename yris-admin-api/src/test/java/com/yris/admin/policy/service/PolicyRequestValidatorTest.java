package com.yris.admin.policy.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.policy.exception.PolicyException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 요청 값 판정 — 정책 슬러그 어휘와 본문 정리(SPEC-FDH-289-admin-be §3.1).
 *
 * <p>본문 정리가 「빈 문자열만 null」인 것이 계약이다. 공백까지 지우면 공백뿐인 본문을 시행할 수 있다는 케이스 25가 저장 단계에서 조용히 막힌다.
 */
class PolicyRequestValidatorTest {

  @Test
  @DisplayName("케이스 16 — 빈 문자열은 null, 공백뿐인 값과 null 은 그대로")
  void normalizesOnlyEmptyBodies() {
    assertThat(PolicyRequestValidator.body("")).isNull();
    assertThat(PolicyRequestValidator.body(null)).isNull();
    assertThat(PolicyRequestValidator.body("  ")).isEqualTo("  ");
    assertThat(PolicyRequestValidator.body("\n제1조 \n")).isEqualTo("\n제1조 \n");
  }

  @Test
  @DisplayName("케이스 6 — 아는 슬러그 둘만 통과하고 나머지는 400 invalid-request")
  void acceptsOnlyKnownSlugs() {
    assertThat(PolicyRequestValidator.slug("privacy-policy")).isEqualTo("privacy-policy");
    assertThat(PolicyRequestValidator.slug("terms")).isEqualTo("terms");

    for (String slug : new String[] {"cookies", "Terms", "", null}) {
      assertThatThrownBy(() -> PolicyRequestValidator.slug(slug))
          .as("slug=%s", slug)
          .isInstanceOfSatisfying(
              PolicyException.class,
              exception ->
                  assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST));
    }
  }

  @Test
  @DisplayName("목록 순서는 privacy-policy, terms 다")
  void listsSlugsInContractOrder() {
    assertThat(PolicyRequestValidator.SLUGS).containsExactly("privacy-policy", "terms");
  }
}
