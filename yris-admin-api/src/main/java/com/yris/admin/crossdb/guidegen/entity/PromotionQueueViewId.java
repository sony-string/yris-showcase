package com.yris.admin.crossdb.guidegen.entity;

import java.io.Serial;
import java.io.Serializable;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@link PromotionQueueView}의 논리 키 — 작품·경계 회차·언어·블록 종류 네 값.
 *
 * <p>이 뷰도 활성 판 포인터를 통과해 만들어지므로 네 값에 실리는 행이 하나다({@link ReviewQueueViewId}와 같은 모양). 판 번호가 키에 없는 이유가
 * 그것이다 — 지나간 판의 승인 상태는 승격 근거가 아니라 뷰의 술어가 이미 걸러 낸다.
 *
 * <p>JPA가 요구하는 형태를 그대로 지킨다: 공개 기본 생성자 · {@code Serializable} · 값 동등성. 셋 중 하나라도 빠지면 매핑이 <strong>부팅
 * 시점에</strong> 터진다.
 */
@Getter
@EqualsAndHashCode
@NoArgsConstructor
@AllArgsConstructor
public class PromotionQueueViewId implements Serializable {

  @Serial private static final long serialVersionUID = 1L;

  private Long animeId;

  private Integer boundaryN;

  private String lang;

  private String blockType;
}
