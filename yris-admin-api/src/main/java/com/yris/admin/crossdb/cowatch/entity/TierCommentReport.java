package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.tier_comment_report} — 댓글 신고 한 건. 받는 쪽은 cowatch-api이고 어드민은 묶어 보고 처리 결과만 적는다.
 *
 * <p>신고자 키({@code reporter_key})는 매핑하지 않는다 — 어드민 화면은 신고자를 보이지 않는다. 처리는 댓글 단위 일괄 UPDATE 한 문장이다.
 */
@Entity
@Table(name = "tier_comment_report")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TierCommentReport {

  /** 신고 사유 — 욕설·분쟁 / 스포일러 / 광고 / 도배 / 기타(글 직접 입력). */
  public enum Reason {
    ABUSE,
    SPOILER,
    ADVERTISING,
    FLOOD,
    OTHER
  }

  /** 처리 대기에서 처리 끝으로만 간다. */
  public enum Status {
    PENDING,
    RESOLVED
  }

  /** 처리 끝의 갈래 — 문제 없음 / 댓글 삭제. */
  public enum Resolution {
    DISMISSED,
    COMMENT_DELETED
  }

  @Id private Long id;

  @Column(name = "comment_id", nullable = false, updatable = false)
  private long commentId;

  @Enumerated(EnumType.STRING)
  @Column(name = "reason", nullable = false, updatable = false)
  private Reason reason;

  /** 기타 사유 글 — 다른 사유면 비어 있다. */
  @Column(name = "reason_text", updatable = false)
  private String reasonText;

  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false)
  private Status status;

  @Enumerated(EnumType.STRING)
  @Column(name = "resolution")
  private Resolution resolution;

  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "resolved_at")
  private Instant resolvedAt;
}
