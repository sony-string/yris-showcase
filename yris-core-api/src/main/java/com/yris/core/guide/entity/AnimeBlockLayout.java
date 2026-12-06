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
 * 작품 기본 노출 구성 한 행 — 어드민이 반영한 것을 서빙이 <strong>읽기만</strong> 한다.
 *
 * <p><strong>{@code @Immutable}이 이 도메인의 계약이다.</strong> 이 표의 쓰기 주체는 어드민(크로스 DB 직접 쓰기)이고 core-api에는
 * INSERT 경로가 아예 없다. 어노테이션이 그 사실을 Hibernate에도 알려 더티 체킹 대상에서 뺀다 — 같은 표를 쓰기까지 하는 어드민 쪽 엔티티가
 * {@code @Immutable}이 아닌 이유가 이것이다.
 *
 * <p>행의 <strong>있음</strong>이 곧 「이 작품에 반영된 구성이 있다」이고, 무엇을 세우는지는 항목({@link AnimeBlockLayoutItem})이
 * 나른다. 반영 시각은 어드민 화면만 쓰므로 여기 싣지 않는다.
 */
@Entity
@Getter
@Immutable
@Table(name = "anime_block_layout")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnimeBlockLayout {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "anime_id")
  private Long animeId;
}
