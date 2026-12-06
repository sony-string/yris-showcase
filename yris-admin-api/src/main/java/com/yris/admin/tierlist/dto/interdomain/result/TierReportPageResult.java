package com.yris.admin.tierlist.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 신고 묶음 한 쪽.
 *
 * @param total 고른 상태의 신고가 있는 댓글 수
 * @param pendingTotal 상태와 관계없이 처리 대기 신고가 있는 댓글 수
 */
public record TierReportPageResult(List<Group> groups, long total, long pendingTotal) {

  public TierReportPageResult {
    groups = List.copyOf(groups);
  }

  /**
   * 댓글 하나의 묶음 — 신고 칸은 고른 상태의 신고만 센다.
   *
   * @param reasonCounts 사유 → 건수. 1건 이상인 사유만 있다
   * @param otherReasons 비지 않은 기타 사유 글, 최신순 최대 5개
   */
  public record Group(
      long commentId,
      String boardId,
      String boardTitle,
      String authorName,
      boolean member,
      String body,
      boolean deleted,
      long reportCount,
      Map<String, Long> reasonCounts,
      List<String> otherReasons,
      Instant lastReportedAt) {}
}
