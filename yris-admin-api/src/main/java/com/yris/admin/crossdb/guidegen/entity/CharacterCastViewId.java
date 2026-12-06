package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link CharacterCastView}의 논리 키 — 출연 목록 표의 기본 키 (작품, 행 키) 그대로다.
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class CharacterCastViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private String entityRef;
}
