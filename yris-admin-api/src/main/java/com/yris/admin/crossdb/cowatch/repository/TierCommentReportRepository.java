package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.TierCommentReport;
import com.yris.admin.crossdb.cowatch.entity.TierCommentReport.Resolution;
import com.yris.admin.crossdb.cowatch.entity.TierCommentReport.Status;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code yris_cowatch.tier_comment_report} 접근 — 댓글별 묶음과 댓글 단위 처리. 빈 집합은 부르는 쪽이 묻지 않는다. */
public interface TierCommentReportRepository extends JpaRepository<TierCommentReport, Long> {

  /** 그 상태의 신고가 있는 댓글 한 쪽 — 마지막 신고가 늦은 댓글이 앞이다. 건수는 댓글 수다. */
  @Query(
      value =
          "select r.commentId as commentId, max(r.createdAt) as lastReportedAt"
              + " from TierCommentReport r where r.status = :status"
              + " group by r.commentId order by max(r.createdAt) desc, r.commentId desc",
      countQuery =
          "select count(distinct r.commentId) from TierCommentReport r where r.status = :status")
  Page<GroupRow> findGroups(@Param("status") Status status, Pageable pageable);

  /** 그 상태의 신고가 있는 댓글 수 — 사이드바 배지의 처리 대기 수다. */
  @Query("select count(distinct r.commentId) from TierCommentReport r where r.status = :status")
  long countCommentsWithStatus(@Param("status") Status status);

  /** 고른 댓글들의 그 상태 신고 — 늦게 들어온 것이 앞이다(기타 사유 글을 최신순으로 자른다). */
  @Query(
      "select r from TierCommentReport r where r.status = :status and r.commentId in :commentIds"
          + " order by r.createdAt desc, r.id desc")
  List<TierCommentReport> findByStatusAmong(
      @Param("status") Status status, @Param("commentIds") Collection<Long> commentIds);

  /** 고른 댓글들의 신고 전부(처리 대기 + 처리 끝) 개수. 신고가 없는 댓글은 행이 없다. */
  @Query(
      "select r.commentId as commentId, count(r) as count from TierCommentReport r"
          + " where r.commentId in :commentIds group by r.commentId")
  List<CommentCount> countAmong(@Param("commentIds") Collection<Long> commentIds);

  /**
   * 그 댓글의 처리 대기 신고를 모두 처리 끝으로 옮긴다.
   *
   * @return 옮긴 신고 수
   */
  @Modifying
  @Query(
      "update TierCommentReport r"
          + " set r.status = :resolved, r.resolution = :resolution, r.resolvedAt = :now"
          + " where r.commentId = :commentId and r.status = :pending")
  int resolvePending(
      @Param("commentId") long commentId,
      @Param("resolution") Resolution resolution,
      @Param("now") Instant now,
      @Param("pending") Status pending,
      @Param("resolved") Status resolved);

  /** 처리 대기 → 처리 끝 — 상태 둘을 부르는 쪽이 매번 넘기지 않게 고정한다. */
  default int resolvePending(long commentId, Resolution resolution, Instant now) {
    return resolvePending(commentId, resolution, now, Status.PENDING, Status.RESOLVED);
  }

  /** 묶음 한 줄 — 댓글과 그 상태의 마지막 신고 시각. */
  interface GroupRow {

    long getCommentId();

    Instant getLastReportedAt();
  }

  /** 댓글 하나의 신고 수. */
  interface CommentCount {

    long getCommentId();

    long getCount();
  }
}
