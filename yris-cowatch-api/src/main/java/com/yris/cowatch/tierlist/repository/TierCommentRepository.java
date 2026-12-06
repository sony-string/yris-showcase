package com.yris.cowatch.tierlist.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 티어표 댓글·답글·신고 행. */
@Repository
public class TierCommentRepository {

  private static final String COLUMNS =
      "id, board_id, parent_id, member_id, guest_name, password_hash, author_visitor_id, body,"
          + " reply_count, deleted_at, created_at";

  /** 목록에 싣는 최상위 댓글 — 삭제됐어도 남은 답글이 있으면 싣는다. */
  private static final String VISIBLE_TOP =
      "board_id = :board AND parent_id IS NULL AND (deleted_at IS NULL OR reply_count > 0)";

  private final JdbcClient jdbcClient;

  public TierCommentRepository(JdbcClient jdbcClient) {
    this.jdbcClient = jdbcClient;
  }

  /**
   * 댓글 행.
   *
   * @param id 댓글
   * @param boardId 티어표 내부 id
   * @param parentId 답글이면 최상위 댓글, 아니면 null
   * @param memberId 회원 작성자 — 비회원이면 null
   * @param guestName 비회원 이름 — 회원이면 null
   * @param passwordHash 비회원 비밀번호 해시 — 회원이면 null
   * @param authorVisitorId 쓴 방문자 번호 — 응답에 싣지 않는다
   * @param body 본문
   * @param replyCount 삭제되지 않은 답글 수
   * @param deletedAt 삭제 시각 — 살아 있으면 null
   * @param createdAt 쓴 시각
   */
  public record CommentRow(
      long id,
      long boardId,
      Long parentId,
      UUID memberId,
      String guestName,
      String passwordHash,
      UUID authorVisitorId,
      String body,
      int replyCount,
      Instant deletedAt,
      Instant createdAt) {

    /** 비밀번호 해시를 가린다 — 행이 로그·예외 메시지에 실려도 해시가 나가지 않게. */
    @Override
    public String toString() {
      return "CommentRow[id=%d, boardId=%d, parentId=%s, member=%s, deleted=%s]"
          .formatted(id, boardId, parentId, memberId != null, deletedAt != null);
    }
  }

  /**
   * 댓글 하나를 넣는다.
   *
   * @return 넣은 행
   */
  public CommentRow insert(
      long boardId,
      Long parentId,
      UUID memberId,
      String guestName,
      String passwordHash,
      UUID authorVisitorId,
      String body) {
    return jdbcClient
        .sql(
            """
            INSERT INTO tier_comment
                   (board_id, parent_id, member_id, guest_name, password_hash, author_visitor_id, body)
            VALUES (:board, :parent, :member, :guestName, :passwordHash, :visitor, :body)
            RETURNING %s
            """
                .formatted(COLUMNS))
        .param("board", boardId)
        .param("parent", parentId)
        .param("member", memberId)
        .param("guestName", guestName)
        .param("passwordHash", passwordHash)
        .param("visitor", authorVisitorId)
        .param("body", body)
        .query(TierCommentRepository::comment)
        .single();
  }

  public Optional<CommentRow> findById(long id) {
    return jdbcClient
        .sql("SELECT " + COLUMNS + " FROM tier_comment WHERE id = :id")
        .param("id", id)
        .query(TierCommentRepository::comment)
        .optional();
  }

  /** 행을 잠그고 읽는다 — 답글 쓰기와 부모 삭제를 줄 세운다. */
  public Optional<CommentRow> findByIdForUpdate(long id) {
    return jdbcClient
        .sql("SELECT " + COLUMNS + " FROM tier_comment WHERE id = :id FOR UPDATE")
        .param("id", id)
        .query(TierCommentRepository::comment)
        .optional();
  }

  /**
   * 최상위 댓글 한 쪽 — 최신순.
   *
   * @param before 이 id보다 오래된 것만 — 첫 쪽이면 null
   */
  public List<CommentRow> topLevelBefore(long boardId, Long before, int limit) {
    String sql =
        "SELECT "
            + COLUMNS
            + " FROM tier_comment WHERE "
            + VISIBLE_TOP
            + (before == null ? "" : " AND id < :before")
            + " ORDER BY id DESC LIMIT :limit";
    JdbcClient.StatementSpec statement =
        jdbcClient.sql(sql).param("board", boardId).param("limit", limit);
    if (before != null) {
      statement = statement.param("before", before);
    }
    return statement.query(TierCommentRepository::comment).list();
  }

  /** {@code after}보다 새 최상위 댓글 — 최신순. */
  public List<CommentRow> topLevelAfter(long boardId, long after, int limit) {
    return jdbcClient
        .sql(
            "SELECT "
                + COLUMNS
                + " FROM tier_comment WHERE "
                + VISIBLE_TOP
                + " AND id > :after ORDER BY id DESC LIMIT :limit")
        .param("board", boardId)
        .param("after", after)
        .param("limit", limit)
        .query(TierCommentRepository::comment)
        .list();
  }

  /** 최상위 댓글마다 삭제되지 않은 답글 앞 {@code perParent}개 — 오래된순. */
  public List<CommentRow> firstReplies(List<Long> parentIds, int perParent) {
    if (parentIds.isEmpty()) {
      return List.of();
    }
    return jdbcClient
        .sql(
            """
            SELECT %s
              FROM (SELECT c.*, row_number() OVER (PARTITION BY parent_id ORDER BY id) AS rn
                      FROM tier_comment c
                     WHERE parent_id IN (:parents) AND deleted_at IS NULL) ranked
             WHERE rn <= :perParent
             ORDER BY parent_id, id
            """
                .formatted(COLUMNS))
        .param("parents", parentIds)
        .param("perParent", perParent)
        .query(TierCommentRepository::comment)
        .list();
  }

  /**
   * 삭제되지 않은 답글 — 오래된순.
   *
   * @param after 이 id보다 새 것만 — 처음부터면 null
   */
  public List<CommentRow> repliesAfter(long parentId, Long after, int limit) {
    String sql =
        "SELECT "
            + COLUMNS
            + " FROM tier_comment WHERE parent_id = :parent AND deleted_at IS NULL"
            + (after == null ? "" : " AND id > :after")
            + " ORDER BY id LIMIT :limit";
    JdbcClient.StatementSpec statement =
        jdbcClient.sql(sql).param("parent", parentId).param("limit", limit);
    if (after != null) {
      statement = statement.param("after", after);
    }
    return statement.query(TierCommentRepository::comment).list();
  }

  /**
   * 삭제 표시를 한다 — 이미 삭제된 댓글은 건드리지 않는다.
   *
   * @return 바꾼 행 수(0 또는 1)
   */
  public int markDeleted(long id) {
    return jdbcClient
        .sql("UPDATE tier_comment SET deleted_at = now() WHERE id = :id AND deleted_at IS NULL")
        .param("id", id)
        .update();
  }

  /** 답글 수를 바꾼다(0 밑으로 내려가지 않는다). */
  public void addReplyCount(long id, int delta) {
    jdbcClient
        .sql(
            "UPDATE tier_comment SET reply_count = GREATEST(reply_count + :delta, 0) WHERE id = :id")
        .param("delta", delta)
        .param("id", id)
        .update();
  }

  public boolean reportExists(long commentId, String reporterKey) {
    return jdbcClient
        .sql(
            """
            SELECT EXISTS (SELECT 1 FROM tier_comment_report
                            WHERE comment_id = :comment AND reporter_key = :reporter)
            """)
        .param("comment", commentId)
        .param("reporter", reporterKey)
        .query(Boolean.class)
        .single();
  }

  /**
   * 신고를 넣는다 — 같은 신고자가 같은 댓글을 이미 신고했으면 아무것도 하지 않는다.
   *
   * @return 넣은 행 수(0 또는 1)
   */
  public int insertReport(long commentId, String reporterKey, String reason, String reasonText) {
    return jdbcClient
        .sql(
            """
            INSERT INTO tier_comment_report (comment_id, reporter_key, reason, reason_text)
            VALUES (:comment, :reporter, :reason, :reasonText)
            ON CONFLICT (comment_id, reporter_key) DO NOTHING
            """)
        .param("comment", commentId)
        .param("reporter", reporterKey)
        .param("reason", reason)
        .param("reasonText", reasonText)
        .update();
  }

  private static CommentRow comment(ResultSet rs, int rowNum) throws SQLException {
    long parent = rs.getLong("parent_id");
    Long parentId = rs.wasNull() ? null : parent;
    return new CommentRow(
        rs.getLong("id"),
        rs.getLong("board_id"),
        parentId,
        rs.getObject("member_id", UUID.class),
        rs.getString("guest_name"),
        rs.getString("password_hash"),
        rs.getObject("author_visitor_id", UUID.class),
        rs.getString("body"),
        rs.getInt("reply_count"),
        TierBoardRepository.instant(rs, "deleted_at"),
        TierBoardRepository.instant(rs, "created_at"));
  }
}
