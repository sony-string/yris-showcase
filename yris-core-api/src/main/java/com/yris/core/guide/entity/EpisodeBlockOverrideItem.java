package com.yris.core.guide.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * 회차 예외 구성의 항목 한 줄.
 *
 * <p>회차 층은 작품 층을 통째로 대신하므로 <strong>자기 순서를 스스로 갖는다</strong> — 작품 층에서 순서만 빌려 오는 형태가 아니다.
 */
@Entity
@Getter
@Immutable
@Table(name = "episode_block_override_item")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EpisodeBlockOverrideItem {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "override_id")
  private Long overrideId;

  @Column(name = "block_type")
  private String blockType;

  @Column(name = "display_order")
  private Integer displayOrder;
}
