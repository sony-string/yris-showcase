package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * {@code yris_cowatch.cowatch_netflix_title} — 같이보기 작품에 붙은 넷플릭스 작품(SD-7).
 *
 * <p>넷플릭스 제목은 저장하지 않는다(NFR-2·LD-3). 제목이 달랐다는 사실({@code title_mismatch})만 남긴다(SD-18).
 */
@Entity
@Table(name = "cowatch_netflix_title")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CowatchNetflixTitle {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  /** 참조는 스칼라 ID다 — 연관 매핑을 두지 않는다(SPEC §5.1). */
  @Column(name = "cowatch_title_id", nullable = false, updatable = false)
  private long cowatchTitleId;

  @Column(name = "netflix_title_id", nullable = false, updatable = false)
  private long netflixTitleId;

  @Enumerated(EnumType.STRING)
  @Column(name = "found_by", nullable = false, updatable = false)
  private FoundBy foundBy;

  @Column(name = "attach_order", nullable = false, updatable = false)
  private int attachOrder;

  @Column(name = "title_mismatch", nullable = false, updatable = false)
  private boolean titleMismatch;

  /** TMDB 회차보다 많아 끼우지 못한 넷플릭스 회차 ID(US-3.4). 끼우기·다시 수집마다 이번 값으로 바뀐다. */
  @JdbcTypeCode(SqlTypes.ARRAY)
  @Column(name = "leftover_video_ids", nullable = false)
  private List<Long> leftoverVideoIds = new ArrayList<>();

  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  private CowatchNetflixTitle(
      long cowatchTitleId,
      long netflixTitleId,
      FoundBy foundBy,
      int attachOrder,
      boolean titleMismatch) {
    this.cowatchTitleId = cowatchTitleId;
    this.netflixTitleId = netflixTitleId;
    this.foundBy = foundBy;
    this.attachOrder = attachOrder;
    this.titleMismatch = titleMismatch;
  }

  public static CowatchNetflixTitle attached(
      long cowatchTitleId,
      long netflixTitleId,
      FoundBy foundBy,
      int attachOrder,
      boolean titleMismatch) {
    return new CowatchNetflixTitle(
        cowatchTitleId, netflixTitleId, foundBy, attachOrder, titleMismatch);
  }

  public void replaceLeftovers(List<Long> leftoverVideoIds) {
    this.leftoverVideoIds = new ArrayList<>(leftoverVideoIds);
  }

  /** 직접 넣은 회차는 남는 회차에서 뺀다(US-3.4). 없으면 그대로다. */
  public boolean removeLeftover(long videoId) {
    if (!leftoverVideoIds.contains(videoId)) {
      return false;
    }
    List<Long> remaining = new ArrayList<>(leftoverVideoIds);
    remaining.remove(Long.valueOf(videoId));
    this.leftoverVideoIds = remaining;
    return true;
  }

  /** 떼기(SD-26) 또는 작품 삭제 — soft delete. */
  public void delete(Instant now) {
    this.deletedAt = now;
  }
}
