package com.yris.core.inquiry.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 비회원 문의의 회신 이메일 — 문의당 최대 한 행이다.
 *
 * <p>문의 컬럼이 아니라 별도 행인 것은 <b>수명이 다르기</b> 때문이다: 접수 3년 뒤 파기 잡이 이 행만 지우고 문의 본문·처리 이력은 남는다. 컬럼이면 파기가 문의
 * 행 UPDATE 가 되어 「문의는 그대로 둔다」는 규칙이 지켜지는지 눈으로 확인할 수 없다.
 *
 * <p>같은 주소를 묶는 방문자 정체성은 두지 않는다 — 비회원은 특정하지 않는다.
 */
@Entity
@Table(name = "visitor_email")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VisitorEmail {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @OneToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "inquiry_id", nullable = false)
  private Inquiry inquiry;

  @Column(nullable = false, length = 254)
  private String email;

  /** 접수 시각이자 파기 기산. 원천은 DB {@code DEFAULT now()}다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  private VisitorEmail(Inquiry inquiry, String email) {
    this.inquiry = inquiry;
    this.email = email;
  }

  public static VisitorEmail of(Inquiry inquiry, String email) {
    return new VisitorEmail(inquiry, email);
  }
}
