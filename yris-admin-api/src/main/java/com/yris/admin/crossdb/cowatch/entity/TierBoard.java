package com.yris.admin.crossdb.cowatch.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * {@code yris_cowatch.tier_board} — 티어표 하나. 어드민은 티어표 목록과 댓글 화면에 제목·공개 식별자를 보이고, 제목을 바꾸고, 티어표를 지우고,
 * 댓글 수를 내린다.
 *
 * <p>매핑하는 칸이 여섯뿐이다. 주인·배치 반영 번호·좋아요 수는 cowatch-api 몫이라 읽지도 쓰지도 않는다. 쓰기는 제목·삭제·댓글 수 모두 칸 하나만 고치는 일괄
 * UPDATE 한 문장이다 — 엔티티를 고쳐 저장하면 매핑한 칸을 읽은 값으로 다시 써서 그사이 cowatch-api가 올린 댓글 수를 덮는다.
 * {@code @Immutable}을 달지 않는 것도 그래서다 — 불변 엔티티는 일괄 UPDATE를 막는다.
 */
@Entity
@Table(name = "tier_board")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TierBoard {

  @Id private Long id;

  /** 공개 식별자({@code t_} + UUID v7 32자리) — 사용자 화면 주소와 어드민 응답의 {@code boardId}다. */
  @Column(name = "board_uid", nullable = false, updatable = false)
  private String boardUid;

  @Column(name = "title", nullable = false, updatable = false)
  private String title;

  /** 삭제되지 않은 댓글 + 답글 수. 쓰기·삭제와 같은 트랜잭션에서 고친다. */
  @Column(name = "comment_count", nullable = false)
  private int commentCount;

  /** 어드민 삭제 시각(LD-18) — 찍히면 어드민 목록과 사용자 화면 모두에서 없는 티어표다. */
  @Column(name = "deleted_at", insertable = false, updatable = false)
  private Instant deletedAt;

  @Column(name = "created_at", insertable = false, updatable = false)
  private Instant createdAt;
}
