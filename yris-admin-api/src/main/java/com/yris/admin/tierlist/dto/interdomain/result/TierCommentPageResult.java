package com.yris.admin.tierlist.dto.interdomain.result;

import java.time.Instant;
import java.util.List;

/** 댓글·답글 한 쪽 — 최신순. */
public record TierCommentPageResult(List<Comment> comments, long total) {

  public TierCommentPageResult {
    comments = List.copyOf(comments);
  }

  /**
   * 댓글 한 줄.
   *
   * @param boardId 티어표 공개 식별자({@code t_…})
   * @param authorName 비회원 이름 또는 회원 현재 닉네임. 탈퇴·프로필 없음이면 null
   * @param body 저장된 본문 — 지운 댓글도 그대로다
   * @param reportCount 신고 전부(처리 대기 + 처리 끝)
   */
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
