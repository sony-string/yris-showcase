package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.TierComment;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * {@code yris_cowatch.tier_comment} 접근 — 어드민 댓글 목록과 관리자 삭제. 티어표 댓글 수 내리기도 삭제의 한 걸음이라 여기 둔다.
 *
 * <p>카운트는 읽고 다시 쓰지 않고 {@code n = n - 1} 한 문장으로 내린다. cowatch-api가 같은 행에 댓글 수를 올리는 것과 겹쳐도 어느 쪽도 사라지지
 * 않는다.
 */
public interface TierCommentRepository extends JpaRepository<TierComment, Long> {

  /** 화면 한 줄의 재료 — 티어표 제목·공개 식별자를 함께 읽는다. */
  String ROW_SELECT =
      "select c.id as id, b.boardUid as boardUid, b.title as boardTitle, c.parentId as parentId,"
          + " c.memberId as memberId, c.guestName as guestName, c.body as body,"
          + " c.deletedAt as deletedAt, c.createdAt as createdAt"
          + " from TierComment c join TierBoard b on b.id = c.boardId";

  /**
   * 목록·건수 공통 조건 — 상태 둘은 서로 배타이고 둘 다 거짓이면 전부다. 검색은 본문·비회원 이름 패턴과 닉네임이 맞은 회원 번호 중 하나다.
   *
   * <p>{@code pattern}이 null이면 회원 번호 목록은 보지 않는다(빈 목록을 넘긴다).
   */
  String PAGE_WHERE =
      " where (:visibleOnly = false or c.deletedAt is null)"
          + " and (:deletedOnly = false or c.deletedAt is not null)"
          + " and (:pattern is null"
          + " or lower(c.body) like :pattern escape '\\'"
          + " or lower(c.guestName) like :pattern escape '\\'"
          + " or c.memberId in :memberIds)";

  /** 댓글·답글 함께 최신순 한 쪽. */
  @Query(
      value = ROW_SELECT + PAGE_WHERE + " order by c.id desc",
      countQuery = "select count(c) from TierComment c" + PAGE_WHERE)
  Page<CommentRow> findPage(
      @Param("visibleOnly") boolean visibleOnly,
      @Param("deletedOnly") boolean deletedOnly,
      @Param("pattern") String pattern,
      @Param("memberIds") Collection<UUID> memberIds,
      Pageable pageable);

  /** 신고 묶음이 고른 댓글들 — 순서는 부르는 쪽이 정한다. 빈 집합은 부르는 쪽이 묻지 않는다. */
  @Query(ROW_SELECT + " where c.id in :ids")
  List<CommentRow> findRows(@Param("ids") Collection<Long> ids);

  /**
   * 관리자 삭제 — 아직 지우지 않은 때만 찍는다.
   *
   * @return 1이면 이번에 지웠다. 0이면 이미 지운 댓글이라 카운트를 내리지 않는다
   */
  @Modifying
  @Query("update TierComment c set c.deletedAt = :now where c.id = :id and c.deletedAt is null")
  int markDeleted(@Param("id") long id, @Param("now") Instant now);

  /** 부모 댓글의 삭제되지 않은 답글 수를 하나 내린다. */
  @Modifying
  @Query("update TierComment c set c.replyCount = c.replyCount - 1 where c.id = :id")
  int decrementReplyCount(@Param("id") long id);

  /** 티어표의 삭제되지 않은 댓글 + 답글 수를 하나 내린다. */
  @Modifying
  @Query("update TierBoard b set b.commentCount = b.commentCount - 1 where b.id = :boardId")
  int decrementCommentCount(@Param("boardId") long boardId);

  /** 화면 한 줄. */
  interface CommentRow {

    long getId();

    String getBoardUid();

    String getBoardTitle();

    Long getParentId();

    UUID getMemberId();

    String getGuestName();

    String getBody();

    Instant getDeletedAt();

    Instant getCreatedAt();
  }
}
