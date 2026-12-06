package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link SubtitleAbsenceQueueView}의 논리 키 — 작품·소스·통산 회차 세 값.
 *
 * <p>행 하나가 「그 작품의, 그 소스에서, 그 회차」 하나를 가리키므로 키가 셋이다. 형태를 {@code @IdClass}로 잡는 이유는 {@link
 * SubtitleMappingViewId}와 같다 — 값들이 뷰에서 평평한 컬럼으로 온다.
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class SubtitleAbsenceQueueViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private String source;

  private Integer episodeOrdinal;
}
