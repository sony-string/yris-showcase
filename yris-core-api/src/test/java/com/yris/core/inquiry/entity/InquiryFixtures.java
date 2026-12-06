package com.yris.core.inquiry.entity;

import org.springframework.test.util.ReflectionTestUtils;

/**
 * 카테고리 행을 코드로 세운다 — 이 서비스에는 카테고리를 만드는 프로덕션 경로가 없기 때문이다(시드와 운영 SQL 이 만든다).
 *
 * <p>엔티티 패키지에 두는 것은 보호 생성자에 닿기 위해서다. 필드를 직접 채우는 방식이라 프로덕션 코드에 «카테고리를 만드는 법»이 생기지 않는다.
 */
public final class InquiryFixtures {

  private InquiryFixtures() {}

  /**
   * @param visitorEmailRequired 비회원 폼의 회신 이메일 필수 여부. {@code null} 이면 회원 전용 창구다
   */
  public static InquiryCategory category(
      String slug, String formType, Boolean visitorEmailRequired, boolean hidden) {
    InquiryCategory category = new InquiryCategory();
    ReflectionTestUtils.setField(category, "id", 1L);
    ReflectionTestUtils.setField(category, "slug", slug);
    ReflectionTestUtils.setField(category, "formType", formType);
    ReflectionTestUtils.setField(category, "visitorEmailRequired", visitorEmailRequired);
    ReflectionTestUtils.setField(category, "hidden", hidden);
    ReflectionTestUtils.setField(category, "displayOrder", 1);
    return category;
  }

  /** 숨기지 않은 자유 서술 카테고리 — 대부분의 케이스가 쓰는 기본형. */
  public static InquiryCategory openCategory() {
    return category("other", "free-text", false, false);
  }
}
