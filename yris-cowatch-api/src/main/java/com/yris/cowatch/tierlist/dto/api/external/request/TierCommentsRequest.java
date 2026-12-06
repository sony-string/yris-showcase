package com.yris.cowatch.tierlist.dto.api.external.request;

import jakarta.validation.constraints.Positive;

/**
 * 최상위 댓글 쪽({@code before}) 또는 새 댓글({@code after}) — 둘을 함께 보내면 형식 위반이다.
 *
 * @param before 이 id보다 오래된 쪽
 * @param after 이 id보다 새 댓글
 * @param size 쪽 크기 — 없으면 20, {@code after}에서는 무시한다
 */
public record TierCommentsRequest(@Positive Long before, @Positive Long after, Integer size) {}
