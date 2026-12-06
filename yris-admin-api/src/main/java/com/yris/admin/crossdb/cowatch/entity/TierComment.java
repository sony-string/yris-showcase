package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.tier_comment} — 티어표 댓글·답글 하나. 쓰는 쪽은 cowatch-api이고 어드민은 읽고 지우기만 한다.
 *
 * <p>비회원 비밀번호 해시와 쓴 브라우저의 방문자 번호는 매핑하지 않는다 — 어드민 화면에 필요 없고, 매핑이 없으면 응답으로 샐 길도 없다.
 *
 * <p>지우기는 {@code deleted_at} 조건 갱신 한 문장이다({@code TierCommentRepository}). 엔티티로 읽고 고치면 그사이
 * cowatch-api가 지운 댓글의 카운트를 한 번 더 내릴 수 있다.
 */
@Entity
@Table(name = "tier_comment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TierComment {

  @Id private Long id;

  @Column(name = "board_id", nullable = false, updatable = false)
  private long boardId;

  /** 답글이면 최상위 댓글 ID. 답글에는 답글이 없다. */
  @Column(name = "parent_id", updatable = false)
  private Long parentId;

  /** 회원 작성자의 core 사용자 식별번호({@code users.uid}). 비회원이면 null이다. */
  @Column(name = "member_id", updatable = false)
  private UUID memberId;

  @Column(name = "guest_name", updatable = false)
  private String guestName;

  @Column(name = "body", nullable = false, updatable = false)
  private String body;

  @Column(name = "reply_count", nullable = false)
  private int replyCount;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;
}
