package com.yris.core.inquiry.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 문의 카테고리 — 목록·폼 정의·접수 판정의 원천이다.
 *
 * <p>이 서비스는 <b>읽기만 한다</b>. 행을 만들고 고치는 것은 마이그레이션 시드와 운영 SQL이라 생성·수정 메서드를 두지 않는다.
 *
 * <p>라벨·안내는 공통 번역 테이블을 가리키는 스칼라 포인터다 — 연관으로 매핑하면 JPA 의 회수(cascade)와 DB 회수 트리거가 같은 행을 두고 다툰다.
 *
 * <p>{@code hidden}은 삭제 대신 쓰는 수단이다: 목록·폼·접수에서만 빠지고 기존 문의는 이 행을 계속 가리킨다.
 */
@Entity
@Table(name = "inquiry_category")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InquiryCategory {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, length = 32)
  private String slug;

  @Column(name = "form_type", nullable = false, length = 32)
  private String formType;

  @Column(name = "label_translation_id", nullable = false)
  private Long labelTranslationId;

  @Column(name = "description_translation_id")
  private Long descriptionTranslationId;

  /**
   * 비회원 폼의 회신 이메일 필수 여부 — <b>값이 없을 수 있다.</b>
   *
   * <p>NULL 은 「거짓」이 아니라 「물음이 성립하지 않는다」다: 회원 전용 창구에서 비회원 이메일의 필수 여부를 묻는 것은 뜻이 없다. 세 상태를 어휘 셋으로 적는 대신
   * 그 자리를 NULL 에 맡겼다 — 관계형에서 「이 열은 이 행에 해당하지 않는다」를 말하는 수단이 원래 그것이다.
   *
   * <p>래퍼 타입이라 그냥 읽으면 언박싱에서 터진다. 이 값을 보는 길은 아래 두 메서드뿐이고, 바깥에서 직접 꺼내 쓰지 않는다.
   */
  @Column(name = "visitor_email_required")
  private Boolean visitorEmailRequired;

  @Column(nullable = false)
  private boolean hidden;

  @Column(name = "display_order", nullable = false)
  private int displayOrder;

  /** 회원이 고를 수 있는가 — 숨긴 카테고리는 목록·폼·접수 어디에도 나오지 않는다. */
  public boolean isOpen() {
    return !hidden;
  }

  /**
   * 비회원이 고를 수 있는가 — 숨기지 않았고, 회신 이메일 필수 여부가 정해져 있어야 한다.
   *
   * <p>값의 <b>있음</b>이 곧 개방이다. 오늘 시드는 여섯 창구가 전부 비회원에게 열려 있어 이 판정이 {@link #isOpen()}과 같은 답을 낸다. 그래도 두
   * 물음을 나눠 두는 것은 회원 전용 창구가 생기는 날 고칠 자리를 여기 하나로 모아 두기 위해서다.
   */
  public boolean isOpenToVisitor() {
    return isOpen() && visitorEmailRequired != null;
  }

  /** 비회원 폼의 회신 이메일이 필수인가. 회원 폼은 계정 이메일을 쓰므로 이 값을 보지 않는다. */
  public boolean isVisitorEmailRequired() {
    return Boolean.TRUE.equals(visitorEmailRequired);
  }
}
