package com.yris.cowatch.tierlist.dto.api.external.response;

/**
 * @param liked 지금 눌린 상태인지
 * @param likeCount 지금 좋아요 수
 */
public record TierLikeResponse(boolean liked, int likeCount) {}
