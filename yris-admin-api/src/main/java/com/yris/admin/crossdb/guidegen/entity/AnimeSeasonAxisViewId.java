package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link AnimeSeasonAxisView}의 논리 키 — 작품·통산 구간 시작 두 값.
 *
 * <p>{@code season}이 NULL 가능이라(시즌 미확보 묶음 행) 키로 못 쓰고, 통산 구간은 겹치지 않아 시작값이 작품 안에서 유일하다 — 근거는 엔티티의
 * {@code firstOrdinal} 주석에 있다. 형태를 {@code @IdClass}로 잡는 이유는 {@link SubtitleMappingViewId}와 같다 — 값들이
 * 뷰에서 평평한 컬럼으로 온다.
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class AnimeSeasonAxisViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private Integer firstOrdinal;
}
