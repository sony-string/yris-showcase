package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link DeltaFieldRuleView}의 논리 키 — 블록·항목 경로·필드 세 값.
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class DeltaFieldRuleViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private String blockType;

  private String itemPath;

  private String field;
}
