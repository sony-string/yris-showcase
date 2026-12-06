package com.yris.cowatch.tierlist.dto.api.external.response;

import java.util.List;

/**
 * 최상위 댓글 한 쪽.
 *
 * @param comments 최신순
 * @param nextBefore 다음 쪽 기준 — 끝이면 null
 */
public record TierCommentPageResponse(List<TierCommentResponse> comments, Long nextBefore) {}
