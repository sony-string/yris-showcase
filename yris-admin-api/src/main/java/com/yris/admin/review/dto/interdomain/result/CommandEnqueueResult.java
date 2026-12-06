package com.yris.admin.review.dto.interdomain.result;

import java.util.UUID;

/**
 * 적재된 명령의 식별자.
 *
 * @param commandId 새 명령 식별자 — 취소가 지목하는 값이다
 */
public record CommandEnqueueResult(UUID commandId) {}
