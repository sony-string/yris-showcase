package com.yris.admin.tierlist.dto.api.external.response;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** 신고 묶음 한 쪽. 칸 정의는 {@code TierReportPageResult}. */
public record TierReportListResponse(List<Group> groups, long total, long pendingTotal) {

  /** 댓글 하나의 묶음. */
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
