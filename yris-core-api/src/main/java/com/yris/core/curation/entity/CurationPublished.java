package com.yris.core.curation.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 섹션 하나가 메인에 서 있다는 사실 — <strong>행의 존재가 곧 게시</strong>다.
 *
 * <p>게시 = 이 행의 INSERT · 철회 = DELETE다. 그래서 상태 컬럼이 없고 상태 머신도 없다. 철회해도 섹션·저작 텍스트·편성·{@code slug}는 전부
 * 남으므로 물리 삭제 금지 규범과 만나지 않는다 — 지우는 대상이 콘텐츠가 아니라 정책이다.
 *
 * <p><strong>{@link CurationSection}으로 나가는 연관을 두지 않는다.</strong> {@code @OneToOne}을 걸면 OSIV off에서 지연
 * 로딩 N+1이 생기고, cascade·orphanRemoval이 붙는 순간 {@link Translation}에서 설명한 회수 주체 다툼이 그대로 반복된다. core-api는
 * 이 테이블을 <strong>읽기만</strong> 하므로(쓰기 = 어드민 크로스 DB) 연관 그래프가 필요 없고, 조회는 JPQL 명시 조인이면 족하다.
 *
 * <p>{@link #sectionId}가 PK 겸 FK다 — PK라서 한 섹션이 두 자리를 점할 수 없고(게시는 0..1), FK가 {@code ON DELETE
 * RESTRICT}라 게시 중인 섹션은 삭제가 막힌다.
 */
@Entity
@Getter
@Table(name = "curation_published")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CurationPublished {

  /** 채번하지 않는다 — 섹션의 PK를 그대로 받는 자연 키다(쓰기 주체는 어드민이고 core-api는 읽기만 한다). */
  @Id
  @Column(name = "section_id")
  private Long sectionId;

  /**
   * 메인 세로 순서. 게시분 전체에서 유일하며 그 제약이 {@code DEFERRABLE INITIALLY IMMEDIATE}라 재정렬이 가능하다.
   *
   * <p>미게시 섹션에는 이 자리가 없다 — 어드민 입장에서 "순서를 정하는 것 = 게시하는 것"이다.
   */
  @Column(name = "display_order")
  private Integer displayOrder;

  /**
   * 게시 이력이 <strong>아니다</strong> — 철회하면 행이 사라지므로 이력이 남지 않는다. 이력이 필요해지면 별도 append-only 테이블로 뺀다.
   *
   * <p>{@code insertable = false}가 선택이 아니다 — 이 컬럼의 원천은 DB의 {@code DEFAULT now()}인데, 평범하게 매핑하면
   * Hibernate가 INSERT에 컬럼을 실으면서 NULL을 보내고 {@code NOT NULL} 위반으로 터진다. INSERT 문에서 컬럼이 빠져야 DEFAULT가
   * 발화한다. {@code updatable = false}는 생성 시각이 갱신 대상이 아니라는 뜻이다(강제: ArchUnit 구조 룰 — {@code
   * yris-docs/context/backend/backend-module.md}).
   */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  /**
   * 갱신 시각. INSERT 시점 값은 {@code created_at}과 같은 DB DEFAULT가 채우므로 {@code insertable = false}지만,
   * <strong>갱신은 열어 둔다</strong> — PostgreSQL에는 UPDATE 자동 갱신이 없어 값을 실제로 쓰는 주체(어드민 · FDH-56)가 있어야 한다.
   * core-api는 이 테이블을 읽기만 하므로 그 경로가 여기엔 없다.
   */
  @Column(name = "updated_at", insertable = false)
  private Instant updatedAt;
}
