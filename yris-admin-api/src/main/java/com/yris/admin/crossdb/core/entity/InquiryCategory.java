package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * {@code yris_core.inquiry_category} — 문의 카테고리. 어드민은 읽기만 한다.
 *
 * <p>행을 만들고 고치는 것은 core 마이그레이션 시드와 운영 SQL 이다. {@code @Immutable}이 그 사실을 코드로 적는다 — 더티 체킹 대상에서 빠져 실수한
 * 쓰기가 UPDATE 로 나가지 않는다.
 *
 * <p>숨김은 사용자 쪽 목록·폼·접수에서만 빼는 값이라 어드민은 숨긴 카테고리도 본다. 그 카테고리의 기존 문의가 계속 조회돼야 하기 때문이다.
 */
@Entity
@Immutable
@Table(name = "inquiry_category")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InquiryCategory {

  @Id private Long id;

  @Column(name = "slug")
  private String slug;

  @Column(name = "label_translation_id")
  private Long labelTranslationId;

  @Column(name = "hidden")
  private boolean hidden;

  @Column(name = "display_order")
  private Integer displayOrder;
}
