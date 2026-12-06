package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link ReviewCardTargetView}의 논리 키 — 뷰 4튜플에 <strong>게시본 안 카드 경로</strong>가 붙은 다섯 값.
 *
 * <p>한 뷰에 카드가 여럿이라 4튜플만으로는 행이 여럿이고, 카드 경로가 그 안에서 카드 한 장을 고른다. 판 번호는 키에 없다 — 이 표면은 활성 판만 내므로 판이 쌓여도
 * 한 카드 경로에 실리는 행은 하나다.
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class ReviewCardTargetViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private Integer boundaryN;

  private String lang;

  private String blockType;

  private String viewPath;
}
