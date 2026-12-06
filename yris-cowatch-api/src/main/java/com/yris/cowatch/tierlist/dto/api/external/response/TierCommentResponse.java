package com.yris.cowatch.tierlist.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 댓글 하나(답글도 같은 모양 — 답글은 {@code replyCount: 0}·{@code replies: []}).
 *
 * @param id 댓글
 * @param parentId 답글이면 최상위 댓글
 * @param author 작성자 — 삭제된 댓글이면 null
 * @param body 본문 — 삭제된 댓글이면 null
 * @param deleted 삭제됐는지
 * @param mine 요청 회원이 쓴 회원 댓글인지
 * @param createdAt 쓴 시각
 * @param replyCount 삭제되지 않은 답글 수
 * @param replies 답글 앞 최대 3개(오래된순)
 */
public record TierCommentResponse(
    long id,
    Long parentId,
    Author author,
    String body,
    boolean deleted,
    boolean mine,
    Instant createdAt,
    int replyCount,
    List<TierCommentResponse> replies) {

  /**
   * @param name 표시 이름 — 회원 이름을 풀지 못하면 null
   * @param member 회원인지
   */
  public record Author(String name, boolean member) {}
}
