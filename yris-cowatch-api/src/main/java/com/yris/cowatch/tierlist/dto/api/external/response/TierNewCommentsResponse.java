package com.yris.cowatch.tierlist.dto.api.external.response;

import java.util.List;

/**
 * 새 최상위 댓글.
 *
 * @param comments 최신순, 최대 50개
 * @param hasMore 더 있는지 — 그러면 클라이언트는 첫 쪽을 다시 받는다
 */
public record TierNewCommentsResponse(List<TierCommentResponse> comments, boolean hasMore) {}
