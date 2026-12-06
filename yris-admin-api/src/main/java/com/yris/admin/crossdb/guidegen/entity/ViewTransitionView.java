package com.yris.admin.crossdb.guidegen.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * 계약 뷰 {@code contract.v_view_transition} — 물질화된 뷰 한 판의 상태 전이 이력(ARCH-FDH-144 §4 · 계약 §2.3).
 *
 * <p>읽기 전용이다. 뷰에는 기본 키 제약이 없어 유일성은 계약이 보장한다 — 전이 번호는 자동 증가 번호라 유일하다. 한 트랜잭션에서 난 전이들은 시각이 같으므로 선후 축은
 * 시각이 아니라 이 번호다(ARCH §4 불변식 ②).
 *
 * <p>12컬럼을 전부 매핑한다. 서버가 더하는 것은 없다 — 뷰 좌표 넷(회차 경계·언어·블록·판)이 그대로 화면 재료다.
 */
@Entity
@Immutable
@Table(name = "v_view_transition", schema = "contract")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ViewTransitionView {

  /** 파이프라인 자동 전이의 행위자 값 — 계약이 사람 이름과 이 값 하나로 주체를 가른다. */
  public static final String ACTOR_PIPELINE = "pipeline";

  @Id
  @Column(name = "transition_id")
  private Long transitionId;

  @Column(name = "anime_id")
  private long animeId;

  @Column(name = "boundary_n")
  private int boundaryN;

  @Column(name = "lang")
  private String lang;

  @Column(name = "block_type")
  private String blockType;

  @Column(name = "version")
  private int version;

  /** 그 판의 첫 상태 전이면 {@code null}이다 — 전 상태가 없다. */
  @Column(name = "from_status")
  private String fromStatus;

  @Column(name = "to_status")
  private String toStatus;

  @Column(name = "actor")
  private String actor;

  @Column(name = "cause")
  private String cause;

  @Column(name = "reason")
  private String reason;

  @Column(name = "occurred_at")
  private Instant occurredAt;
}
