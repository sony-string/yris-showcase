package com.yris.cowatch.tierlist.dto.interdomain.result;

/**
 * 좋아요 결과.
 *
 * @param liked 지금 눌린 상태인지
 * @param likeCount 지금 좋아요 수
 */
public record TierLikeResult(boolean liked, int likeCount) {}
