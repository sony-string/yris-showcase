package com.yris.cowatch.tierlist.dto.api.external.response;

import java.util.List;

/**
 * 답글 목록.
 *
 * @param replies 오래된순, 최대 50개
 * @param hasMore 더 있는지
 */
public record TierRepliesResponse(List<TierCommentResponse> replies, boolean hasMore) {}
