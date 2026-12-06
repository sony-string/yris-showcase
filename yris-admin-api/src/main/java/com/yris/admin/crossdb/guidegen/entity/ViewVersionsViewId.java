package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link ViewVersionsView}의 논리 키 — 뷰 4튜플에 <strong>판 번호가 붙은</strong> 다섯 값.
 *
 * <p>형제 뷰들과 키 모양이 다른 유일한 표면이다. 이쪽은 활성 판 포인터를 통과하지 않고 그 뷰가 지나온 판을 전부 싣기 때문에, 네 값만으로는 행이 여럿이 된다 — 좁히지
 * 않으면 1차 캐시가 서로 다른 판을 한 식별자 아래로 합쳐 <strong>결과만 조용히 틀어진다</strong>.
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class ViewVersionsViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private Integer boundaryN;

  private String lang;

  private String blockType;

  private Integer version;
}
