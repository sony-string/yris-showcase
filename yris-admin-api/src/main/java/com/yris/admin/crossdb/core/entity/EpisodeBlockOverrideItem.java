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
 * 회차 예외 구성의 항목 하나.
 *
 * <p>구성 규칙은 {@link AnimeBlockLayoutItem}과 같다 — 행의 존재가 「고름」이고, 순서는 1부터 빠짐없이 이어진다.
 */
@Entity
@Table(name = "episode_block_override_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EpisodeBlockOverrideItem {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "override_id", updatable = false)
  private Long overrideId;

  @Column(name = "block_type", nullable = false)
  private BlockType blockType;

  @Column(name = "display_order", nullable = false)
  private Integer displayOrder;

  private EpisodeBlockOverrideItem(Long overrideId, BlockType blockType, Integer displayOrder) {
    this.overrideId = overrideId;
    this.blockType = blockType;
    this.displayOrder = displayOrder;
  }

  public static EpisodeBlockOverrideItem of(
      long overrideId, BlockType blockType, int displayOrder) {
    return new EpisodeBlockOverrideItem(overrideId, blockType, displayOrder);
  }
}
