package com.yris.admin.crossdb.core.entity;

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
 * {@code yris_core.curation_item} — 섹션에 담긴 작품 카드 한 장.
 *
 * <p><strong>삽입 전용으로 쓴다.</strong> 저장 요청이 항목의 전체 상태라(단층 편집) 저장은 그 섹션의 항목 전량을 지우고 요청대로 다시 세운다 — 항목
 * 식별자가 계약에 나가지 않으므로 행의 연속성을 지킬 이유가 없고, 갱신·순서 맞바꾸기의 유니크 제약 곡예가 통째로 사라진다. 지운 행의 추천 이유 번역은 DB 회수 트리거가
 * 함께 지운다.
 *
 * <p>수정 메서드가 없는 것이 그 규율의 표현이다 — 이 행을 고치고 싶으면 지우고 다시 만든다.
 */
@Entity
@Table(name = "curation_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CurationItem {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "section_id", nullable = false, updatable = false)
  private Long sectionId;

  @Column(name = "anime_id", nullable = false, updatable = false)
  private Long animeId;

  /** 섹션 안 순서(1부터). 원천은 요청 배열 순서이고 서버가 재부여한 값이다. */
  @Column(name = "display_order", nullable = false, updatable = false)
  private Integer displayOrder;

  /** 추천 이유 번역 행 포인터. 미저작이면 null이다. */
  @Column(name = "recommendation_reason_translation_id", updatable = false)
  private Long recommendationReasonTranslationId;

  private CurationItem(
      Long sectionId, Long animeId, Integer displayOrder, Long recommendationReasonTranslationId) {
    this.sectionId = sectionId;
    this.animeId = animeId;
    this.displayOrder = displayOrder;
    this.recommendationReasonTranslationId = recommendationReasonTranslationId;
  }

  /**
   * 요청 배열의 한 자리를 행으로 세운다.
   *
   * @param recommendationReasonTranslationId 같은 트랜잭션에서 방금 만든 추천 이유 번역 행 — 미저작이면 null
   */
  public static CurationItem composed(
      Long sectionId, Long animeId, int displayOrder, Long recommendationReasonTranslationId) {
    return new CurationItem(sectionId, animeId, displayOrder, recommendationReasonTranslationId);
  }
}
