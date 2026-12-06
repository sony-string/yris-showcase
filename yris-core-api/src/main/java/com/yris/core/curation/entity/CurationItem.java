package com.yris.core.curation.entity;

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
 * 섹션에 작품 하나를 편성한 행.
 *
 * <p>이 행에는 게시 상태 컬럼이 <strong>없다</strong> — 항목 노출은 <strong>섹션의 게시 행 존재</strong> ∧ 작품 {@code
 * publishStatus}에서 파생될 뿐 자체 상태 머신을 갖지 않는다(두 축의 게시 표현이 갈린다).
 *
 * <p>부모(섹션·작품) 참조는 물리 FK이되 <strong>제한 삭제</strong>다. 삭제 원자성은 DB 연쇄가 아니라 앱 트랜잭션이 진다.
 */
@Entity
@Getter
@Table(name = "curation_item")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CurationItem {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "section_id")
  private Long sectionId;

  @Column(name = "anime_id")
  private Long animeId;

  @Column(name = "display_order")
  private Integer displayOrder;

  /** 추천 이유 번역 포인터. 미저작이 정상이라 nullable이고, 결손은 카드에서 그 행만 collapse된다. */
  @Column(name = "recommendation_reason_translation_id")
  private Long recommendationReasonTranslationId;
}
