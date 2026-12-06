package com.yris.admin.tierlist.dto.api.external.response;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 채팅 신고 묶음 한 쪽. 칸 정의는 {@code TierChatReportPageResult}. */
public record TierChatReportListResponse(List<Group> groups, long total, long pendingTotal) {

  /** 메시지 하나의 묶음. */
  public record Group(
      UUID messageId,
      String boardId,
      String boardTitle,
      String authorName,
      String body,
      Instant sentAt,
      long reportCount,
      Map<String, Long> reasonCounts,
      List<String> otherReasons,
      Instant lastReportedAt,
      String resolution) {}
}
