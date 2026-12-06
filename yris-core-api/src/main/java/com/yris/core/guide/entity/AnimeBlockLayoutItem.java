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
 * 작품 기본 구성의 항목 한 줄 — 어떤 블록이 몇 번째 자리에 서는가.
 *
 * <p>구성 행으로 나가는 연관을 두지 않는다({@code layoutId}가 스칼라다). 이 도메인의 다른 엔티티들과 같은 이유다 — 연관을 두면 서빙이 의도치 않게 그래프를
 * 타고 더 읽게 되고, 읽기 전용 표에 lazy 프록시가 붙을 이득이 없다.
 *
 * <p>{@code blockType}은 어휘 검사 없는 문자열이다. 허용값을 지키는 자리는 어드민의 반영 요청 검증 하나뿐이고, 서빙은 <strong>거르는
 * 쪽</strong>이라 모르는 값이 들어와도 게시본에 없으면 자연히 빠진다.
 */
@Entity
@Getter
@Immutable
@Table(name = "anime_block_layout_item")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnimeBlockLayoutItem {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "layout_id")
  private Long layoutId;

  @Column(name = "block_type")
  private String blockType;

  @Column(name = "display_order")
  private Integer displayOrder;
}
