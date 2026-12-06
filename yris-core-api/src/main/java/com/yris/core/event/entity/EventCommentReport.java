package com.yris.core.event.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 이벤트 댓글 신고 한 건 — 회원 신고자 칸과 방문자 번호 칸 중 정확히 하나가 찬다.
 *
 * <p>이벤트 키를 따로 들지 않는다. 신고는 댓글 번호에 매이고, 그 댓글이 어느 이벤트 것인지는 댓글이 안다.
 *
 * <p>생성 메서드를 두지 않는다. 넣기는 UNIQUE 제약을 중재자로 쓰는 네이티브 upsert 만 하고({@link
 * com.yris.core.event.repository.EventCommentReportRepository}), 엔티티는 저장소의 매핑으로만 쓴다.
 */
@Entity
@Table(name = "event_comment_report")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EventCommentReport {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "comment_id", nullable = false)
  private Long commentId;

  @Column(name = "reporter_user_id")
  private Long reporterUserId;

  @Column(name = "reporter_visitor_id")
  private UUID reporterVisitorId;

  /** 신고 시각. 원천은 DB {@code DEFAULT now()}다. */
  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;
}
