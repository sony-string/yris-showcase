package com.yris.cowatch.tierlist.dto.interdomain.result;

import java.util.List;

/**
 * 최상위 댓글 한 쪽 또는 새 댓글.
 *
 * @param comments 최신순
 * @param nextBefore 다음 쪽 기준 — 끝이거나 새 댓글 요청이면 null
 * @param hasMore 새 댓글이 더 있는지 — 쪽 요청이면 false
 */
public record TierCommentsResult(
    List<TierCommentResult> comments, Long nextBefore, boolean hasMore) {}
