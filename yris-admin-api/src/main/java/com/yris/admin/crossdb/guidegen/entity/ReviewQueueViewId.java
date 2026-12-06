package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link ReviewQueueView}의 논리 키 — 작품·경계 회차·언어·블록 종류 네 값.
 *
 * <p>뷰가 단일 유일 컬럼을 주지 않아 복합키를 쓴다. {@code @EmbeddedId}가 아니라 {@code @IdClass}인 것은 네 값이 뷰에서 <strong>평평한
 * 컬럼</strong>으로 오기 때문이다 — 묶음 타입을 끼우면 엔티티 필드가 한 단 깊어지는데, 읽기 전용 표면에서 그 깊이가 사는 값이 없다.
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성. 셋 중 하나라도 빠지면 매핑이 <strong>부팅
 * 시점에</strong> 터진다.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class ReviewQueueViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private Integer boundaryN;

  private String lang;

  private String blockType;
}
