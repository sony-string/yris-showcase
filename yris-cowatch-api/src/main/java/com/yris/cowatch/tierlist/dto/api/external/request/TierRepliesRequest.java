package com.yris.cowatch.tierlist.dto.api.external.request;

import jakarta.validation.constraints.Positive;

/**
 * 답글 목록.
 *
 * @param after 이 id보다 새 답글 — 없으면 처음부터
 */
public record TierRepliesRequest(@Positive Long after) {}
