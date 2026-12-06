package com.yris.core.event.dto.interdomain.result;

import java.util.List;

/**
 * 이벤트 댓글 목록 한 쪽.
 *
 * @param items 최신순 댓글. 탈퇴 회원 댓글을 빼므로 {@code limit}보다 적을 수 있다
 * @param nextCursor 다음 쪽을 부를 커서(이 쪽에서 마지막으로 훑은 댓글 번호). 더 없으면 null
 */
public record EventCommentPageResult(List<EventCommentResult> items, Long nextCursor) {}
