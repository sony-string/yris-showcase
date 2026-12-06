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
 * 작품 기본 구성의 항목 하나 — 「이 블록이 이 자리에 선다」.
 *
 * <p>행이 있다는 것 자체가 「고름」이다. 고르지 않은 블록은 거짓 값을 든 행이 아니라 <strong>행이 없다</strong> — 그래서 선택 여부 컬럼이 없다.
 *
 * <p>{@link #displayOrder}는 1부터 항목 수까지 빠짐없이 이어진다. 빈 자리를 허용하면 순서를 바꾸는 쪽이 매번 「빈 자리를 어떻게 메울 것인가」를 따져야
 * 해서 조작 규칙이 복잡해진다. 그 규칙은 반영 요청 검증이 지고, 데이터베이스는 한 구성 안의 유일성까지만 진다.
 */
@Entity
@Table(name = "anime_block_layout_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnimeBlockLayoutItem {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "layout_id", updatable = false)
  private Long layoutId;

  @Column(name = "block_type", nullable = false)
  private BlockType blockType;

  @Column(name = "display_order", nullable = false)
  private Integer displayOrder;

  private AnimeBlockLayoutItem(Long layoutId, BlockType blockType, Integer displayOrder) {
    this.layoutId = layoutId;
    this.blockType = blockType;
    this.displayOrder = displayOrder;
  }

  public static AnimeBlockLayoutItem of(long layoutId, BlockType blockType, int displayOrder) {
    return new AnimeBlockLayoutItem(layoutId, blockType, displayOrder);
  }
}
