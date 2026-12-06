package com.yris.admin.tierlist.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/** 댓글·답글 한 쪽 — 최신순. 칸 정의는 {@code TierCommentPageResult}. */
public record TierCommentListResponse(List<Comment> comments, long total) {

  /** 댓글 한 줄. */
  public record Comment(
      long id,
      String boardId,
      String boardTitle,
      Long parentId,
      String authorName,
      boolean member,
      String body,
      boolean deleted,
      long reportCount,
      Instant createdAt) {}
}
