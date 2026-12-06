package com.yris.cowatch.tierlist.dto.interdomain.result;

import java.util.List;

/**
 * 답글 목록.
 *
 * @param replies 오래된순
 * @param hasMore 더 있는지
 */
public record TierRepliesResult(List<TierCommentResult> replies, boolean hasMore) {}
