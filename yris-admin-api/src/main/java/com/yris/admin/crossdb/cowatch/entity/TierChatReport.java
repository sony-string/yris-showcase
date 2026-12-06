package com.yris.admin.crossdb.cowatch.entity;

import com.yris.admin.crossdb.cowatch.entity.TierCommentReport.Reason;
import com.yris.admin.crossdb.cowatch.entity.TierCommentReport.Status;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.tier_chat_report} — 채팅 신고 한 건. 받는 쪽은 cowatch-api이고 어드민은 묶어 보고 처리 결과만 적는다.
 *
 * <p>채팅 원본은 저장되지 않아 이 행의 복사본({@code body})이 볼 수 있는 전부이고 지울 대상이 없다. 사유·상태 어휘는 댓글 신고와 같다.
 *
 * <p>보낸 사람·신고자 키({@code author_key}·{@code reporter_key})는 매핑하지 않는다 — 방문자 번호·회원 ID라 어드민 화면에 보이지
 * 않는다. 처리는 메시지 단위 일괄 UPDATE 한 문장이다.
 */
@Entity
@Table(name = "tier_chat_report")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TierChatReport {

  /** 처리 끝의 갈래 — 문제 없음 / 위반 확인. */
  public enum Resolution {
    DISMISSED,
    CONFIRMED
  }

  @Id private Long id;

  @Column(name = "board_id", nullable = false, updatable = false)
  private long boardId;

  @Column(name = "message_id", nullable = false, updatable = false)
  private UUID messageId;

  /** 보낸 사람 이름 복사본 — 비어 있을 수 있다. */
  @Column(name = "author_name", updatable = false)
  private String authorName;

  @Column(name = "body", nullable = false, updatable = false)
  private String body;

  @Column(name = "sent_at", nullable = false, updatable = false)
  private Instant sentAt;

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
