package com.yris.core.inquiry.entity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 창구를 고를 수 있는가 — 경로별 판정과, 회신 이메일 필수 여부가 비어 있을 때의 뜻. */
class InquiryCategoryTest {

  @Test
  @DisplayName("숨긴 창구는 두 경로 모두에서 고를 수 없다")
  void hiddenCategoryIsClosedToBothPaths() {
    InquiryCategory category = InquiryFixtures.category("other", "free-text", false, true);

    assertThat(category.isOpen()).isFalse();
    assertThat(category.isOpenToVisitor()).isFalse();
  }

  // NULL 은 「이메일이 필요 없다」가 아니라 「그 물음이 성립하지 않는다」다 — 회원 전용 창구의 표현이
  // 값의 부재이므로, 부재를 거짓으로 읽으면 그 창구가 조용히 열린다.
  @Test
  @DisplayName("회신 이메일 필수 여부가 비어 있으면 회원 전용이라 비회원에게 닫힌다")
  void categoryWithoutVisitorEmailRuleIsMemberOnly() {
    InquiryCategory category =
        InquiryFixtures.category("account-closure", "free-text", null, false);

    assertThat(category.isOpen()).isTrue();
    assertThat(category.isOpenToVisitor()).isFalse();
    // 언박싱으로 터지지 않고 거짓을 돌려준다 — 비회원 폼을 조립할 일이 없는 창구다.
    assertThat(category.isVisitorEmailRequired()).isFalse();
  }

  @Test
  @DisplayName("값이 있으면 비회원에게 열리고, 필수 여부는 그 값이 정한다")
  void presentValueOpensCategoryAndDecidesRequirement() {
    InquiryCategory required = InquiryFixtures.category("partnership", "titled-text", true, false);
    InquiryCategory optional = InquiryFixtures.category("other", "free-text", false, false);

    assertThat(required.isOpenToVisitor()).isTrue();
    assertThat(required.isVisitorEmailRequired()).isTrue();
    assertThat(optional.isOpenToVisitor()).isTrue();
    assertThat(optional.isVisitorEmailRequired()).isFalse();
  }
}
