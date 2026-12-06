package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code yris_core.visitor_email} — 비회원 문의의 회신 이메일. 어드민은 읽기만 한다.
 *
 * <p>행이 없다고 「입력하지 않았다」로 단정할 수 없다 — 접수 3년 뒤 파기 잡이 지운 뒤에도 같은 모습이다. 그 둘을 가르는 것은 접수 시각이고, 판정은 어드민 서비스가
 * 한다.
 */
@Entity
@Immutable
@Table(name = "visitor_email")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VisitorEmail {

  @Id private Long id;

  @Column(name = "inquiry_id")
  private Long inquiryId;

  @Column(name = "email")
  private String email;

  @Column(name = "created_at")
  private Instant createdAt;
}
