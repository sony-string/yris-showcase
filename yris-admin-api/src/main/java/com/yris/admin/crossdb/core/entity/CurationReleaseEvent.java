package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code yris_core.curation_release_event} — 게시 구성 반영 이력. append-only라 수정 메서드가 없다.
 *
 * <p>게시 구성 반영과 <strong>같은 트랜잭션</strong>에서 적재된다 — 이 표가 {@code yris_core}에 사는 이유이고, «기록 누락 0건» 수용 기준의
 * 구현 지점이다.
 *
 * <p>구성 스냅샷은 참조가 아니라 값이다. 섹션이 삭제·개명된 뒤에도 그때 무엇이 나갔는지 그때 이름으로 읽힌다 — 「이 구성 불러오기」가 빠진 섹션을 이름으로 안내하는
 * 재료가 이것이다.
 */
@Entity
@Table(name = "curation_release_event")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CurationReleaseEvent {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /** 원천이 DB다(DEFAULT now()) — 받아만 온다. */
  @Column(name = "applied_at", insertable = false, updatable = false)
  private Instant appliedAt;

  @Column(name = "actor_name", nullable = false, updatable = false)
  private String actorName;

  /**
   * 적용 후 게시 구성 전량 — JSON 배열 문자열. 원소 키는 소유 스키마의 문서 그대로 snake_case({@code section_id}·{@code
   * slug}·{@code title_ko}·{@code title_en}·{@code display_order})다. 전량 비우기 반영은 빈 배열로 남는다.
   */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "composition", nullable = false, updatable = false)
  private String composition;

  private CurationReleaseEvent(String actorName, String composition) {
    this.actorName = actorName;
    this.composition = composition;
  }

  /** 반영 한 번의 기록. 반영 트랜잭션 안에서만 만든다. */
  public static CurationReleaseEvent applied(String actorName, String composition) {
    return new CurationReleaseEvent(actorName, composition);
  }
}
