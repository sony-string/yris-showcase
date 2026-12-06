package com.yris.core.event.dto.api.external.response;

import java.util.List;

/**
 * 이벤트 댓글 목록 200 응답.
 *
 * @param items 그 이벤트의 최신순 댓글. 가린 댓글·탈퇴 회원 댓글은 빠진다 — 그래서 {@code limit}보다 적어도 다음 쪽이 있을 수 있다
 * @param nextCursor 다음 쪽 커서(불투명 문자열). 더 없으면 null
 */
public record EventCommentListResponse(List<EventCommentResponse> items, String nextCursor) {}
