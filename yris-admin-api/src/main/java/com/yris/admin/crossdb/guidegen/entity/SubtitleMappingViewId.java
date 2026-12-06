package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link SubtitleMappingView}의 논리 키 — 작품·소스·엔트리·파일 네 값.
 *
 * <p>뷰가 단일 유일 컬럼을 주지 않아 복합키를 쓴다. 자막 축의 식별은 엔트리와 파일 두 값이며, 소스측 키를 한 값으로 담은 컬럼이 이 표면에는 없다.
 *
 * <p>{@code @IdClass}인 것은 네 값이 뷰에서 <strong>평평한 컬럼</strong>으로 오기 때문이다 — 묶음 타입을 끼우면 읽기 전용 표면에서 사는 값
 * 없이 필드만 한 단 깊어진다({@link ReviewQueueViewId}가 같은 판단을 먼저 했다).
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성. 셋 중 하나라도 빠지면 매핑이 <strong>부팅
 * 시점에</strong> 터진다.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class SubtitleMappingViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private String source;

  private String entry;

  private String file;
}
