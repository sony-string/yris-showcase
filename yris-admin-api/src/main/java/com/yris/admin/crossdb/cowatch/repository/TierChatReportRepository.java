package com.yris.admin.crossdb.cowatch.repository;

import com.yris.admin.crossdb.cowatch.entity.TierChatReport;
import com.yris.admin.crossdb.cowatch.entity.TierChatReport.Resolution;
import com.yris.admin.crossdb.cowatch.entity.TierCommentReport.Status;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** {@code yris_cowatch.tier_chat_report} 접근 — 메시지별 묶음과 메시지 단위 처리. 빈 집합은 부르는 쪽이 묻지 않는다. */
public interface TierChatReportRepository extends JpaRepository<TierChatReport, Long> {

  /** 그 상태의 신고가 있는 메시지 한 쪽 — 마지막 신고가 늦은 메시지가 앞이다. 건수는 메시지 수다. */
  @Query(
      value =
          "select r.messageId as messageId, max(r.createdAt) as lastReportedAt"
              + " from TierChatReport r where r.status = :status"
              + " group by r.messageId order by max(r.createdAt) desc, r.messageId desc",
      countQuery =
          "select count(distinct r.messageId) from TierChatReport r where r.status = :status")
  Page<GroupRow> findGroups(@Param("status") Status status, Pageable pageable);

  /** 그 상태의 신고가 있는 메시지 수 — 처리 끝 쪽에서도 처리 대기 숫자를 낸다. */
  @Query("select count(distinct r.messageId) from TierChatReport r where r.status = :status")
  long countMessagesWithStatus(@Param("status") Status status);

  /** 고른 메시지들의 그 상태 신고 — 늦게 들어온 것이 앞이다(기타 사유 글을 최신순으로 자른다). */
  @Query(
      "select r from TierChatReport r where r.status = :status and r.messageId in :messageIds"
          + " order by r.createdAt desc, r.id desc")
  List<TierChatReport> findByStatusAmong(
      @Param("status") Status status, @Param("messageIds") Collection<UUID> messageIds);

  /** 그 메시지의 신고 하나 — 없는 메시지를 가르고 감사 기록 표지를 얻는다. */
  Optional<TierChatReport> findFirstByMessageIdOrderByIdDesc(UUID messageId);

  /**
   * 그 메시지의 처리 대기 신고를 모두 처리 끝으로 옮긴다.
   *
   * @return 옮긴 신고 수
   */
  @Modifying
  @Query(
      "update TierChatReport r"
          + " set r.status = :resolved, r.resolution = :resolution, r.resolvedAt = :now"
          + " where r.messageId = :messageId and r.status = :pending")
  int resolvePending(
      @Param("messageId") UUID messageId,
      @Param("resolution") Resolution resolution,
      @Param("now") Instant now,
      @Param("pending") Status pending,
      @Param("resolved") Status resolved);

  /** 처리 대기 → 처리 끝 — 상태 둘을 부르는 쪽이 매번 넘기지 않게 고정한다. */
  default int resolvePending(UUID messageId, Resolution resolution, Instant now) {
    return resolvePending(messageId, resolution, now, Status.PENDING, Status.RESOLVED);
  }

  /** 묶음 한 줄 — 메시지와 그 상태의 마지막 신고 시각. */
  interface GroupRow {

    UUID getMessageId();

    Instant getLastReportedAt();
  }
}
