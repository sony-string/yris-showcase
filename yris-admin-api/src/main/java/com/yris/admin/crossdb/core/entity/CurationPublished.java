package com.yris.admin.crossdb.core.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

/**
 * {@code yris_core.curation_published} — 게시 정책. <strong>행의 존재가 곧 게시</strong>이고 게시 = INSERT · 철회 =
 * DELETE다.
 *
 * <p><strong>삽입 전용으로 쓴다.</strong> 반영은 전량 교체다 — 소유 스키마가 {@code ON CONFLICT}를 쓸 수 없는 구조라(DEFERRABLE
 * 유니크는 중재자가 될 수 없다) 자리 교체는 명시적 DELETE + INSERT이고, 그 규율이 이 엔티티에서 수정 메서드 부재로 나타난다.
 *
 * <p>{@link Persistable}을 구현해 항상 «새 행»이라고 답한다 — 식별자가 배정이 아니라 지정(섹션 식별자)이라, 이것이 없으면 save가 병합 판정을 하려고
 * SELECT를 한 번 더 던진다. 읽기는 이 엔티티로 하지 않으므로(모수 조회는 네이티브 프로젝션) 거짓 «새 행» 판정이 생길 자리가 없다.
 */
@Entity
@Table(name = "curation_published")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CurationPublished implements Persistable<Long> {

  /** PK 겸 FK — 한 섹션은 게시 자리를 최대 하나 가진다. */
  @Id
  @Column(name = "section_id")
  private Long sectionId;

  /** 게시 순서(1부터). 전체 UNIQUE(DEFERRABLE)라 미게시 섹션에는 순서 자리가 없다. */
  @Column(name = "display_order", nullable = false, updatable = false)
  private Integer displayOrder;

  /** 원천이 DB다(DEFAULT now()) — 받아만 온다. 철회하면 행이 사라지므로 이력용이 아니다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "updated_at", insertable = false, updatable = false)
  private Instant updatedAt;

  private CurationPublished(Long sectionId, Integer displayOrder) {
    this.sectionId = sectionId;
    this.displayOrder = displayOrder;
  }

  /** 게시 구성의 한 자리. 순서의 원천은 반영 요청의 배열 순서다. */
  public static CurationPublished at(Long sectionId, int displayOrder) {
    return new CurationPublished(sectionId, displayOrder);
  }

  @Override
  public Long getId() {
    return sectionId;
  }

  @Override
  public boolean isNew() {
    return true;
  }
}
