package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link GlossaryManualTermView}의 논리 키 — 작품과 <strong>정규화 표면</strong> 두 값.
 *
 * <p>원 표면이 아니라 정규화 표면이 축이다. 계약이 공백·구두점을 털고 소문자로 접은 키로 유일성을 판정하므로 「Grand Line」과 「Grand-Line」이 한 행이다
 * — 원 표면을 키로 잡으면 같은 행이 둘로 보인다.
 *
 * <p>{@code @IdClass}인 것과 JPA가 요구하는 형태(공개 기본 생성자 · {@code Serializable} · 값 동등성)의 근거는 {@link
 * SourceMappingViewId}에 있다 — 같은 이유로 같은 형태다.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class GlossaryManualTermViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private String surfaceKey;
}
